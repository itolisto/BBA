# Round 2: suppliers and payables (R-1, R-3, N-8 with R-22, N-14, R-23, PL/PE, BR-SUP-007, BR-SUP-008, inactivation)

Drafted 2026-12-08 for the chat round (plan §4, round 2).
- Every V231 line was re-checked by grep on `docs/prototype3/ASTRA_V231.html`. The suppliers' workspace is the script
  `astra-v137-suppliers-js` (L27089–27150); the third parties are `te141` (L27154–27190); Treasury's payment is `astra-v109-treasury`
  (L26440–26930).
- Rules are quoted from `backend/rules/`. The c-cards are quoted from `~/.claude/plans/v136-parity/decisions-2026-12-07.txt` (letters in
  `answers-2026-12-07.txt`), and the declined options from `v136-parity/drafts/*.json`. Earlier cards (c-01, c-25, c-28, c-31, c-38) are
  quoted from the 2026-12-01 review (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md:270`) and the older plan
  (`~/.claude/plans/based-on-the-pdf-jazzy-ripple-…md:136–150`).
- Default for a reversal of an answer or a Confirmed rule: **ours stands**, unless V231 shows a concrete reason. Where it does, the point
  says so.
- How to answer: one line per point, for example `R-1 a, R-3 a, N-8 b, …`. A point you skip takes its recommendation.

**Where each point lands.**
- **T-SUP** (`partners.sup`, rework of built slices) and the 14x slices (lists `v136-parity/lists/14-split.md`, `14a.md`).
- Slice 16 has **no list yet**: only its plan row, `v136-parity-plan.md:143`.

| # | Point | Recommendation | Lands in | Accountant |
|---|---|---|---|---|
| 2.1 | R-1 change to an ACTIVO supplier | a: ours stands (BR-SUP-001) | T-SUP only if overturned | no |
| 2.2 | R-3 numbering of every new code | a: every new type `TIPO-YYYY-NNNNNN`; no type that duplicates one we have | each slice | no |
| 2.3 | N-8 + R-22 authorised third parties | b: master approved by another person, cheque only, the payment keeps its approval | 14b | no |
| 2.4 | N-14 documents and DTE tabs | a: both in, documents PDF and images only | T-SUP | no |
| 2.5 | R-23 internal number and bank reference after posting | c: PAG stays the number; the bank reference may follow the posting | 14b | no |
| 2.6 | PL/PE types and 211010105 | b: type as an attribute; 211010105 bound to PE through the role | T-SUP + 16 | yes (account) |
| 2.7 | BR-SUP-007 identifier per country | a: as c-38 a, unique per country for PE | 16 | no |
| 2.8 | BR-SUP-008 defaults | b: CHEQUE and 0 days; regimes left to choose | T-SUP | no |
| 2.9 | Inactivation refusals | a: add open orders now, imports with 16 | T-SUP + 16 | no |

**Already agreed with V231, not asked:**
- A new supplier goes through review and then authorisation by a third person, with a reason to reject (BR-APR-002, BR-SUP-003; V231
  L27132).
- Only ACTIVO suppliers are offered to purchasing and treasury (BR-SUP-003; V231 L27144).
- The aging is printable and filtered (UC-PAY-005).

**Ours stands, not asked (bucket 2 of the plan):**
- BR-SUP-009: V231 never clears the verification marks; the capturer ticks them in the same form (L27127 `verificadoFiscal`,
  `verificadoBancario`).
- BR-SUP-005: V231 has INACTIVO only, no BLOQUEADO, and no reactivation (L27134).
- BR-PAY-017: V231's Treasury prepares and "Contabilidad" posts, with no check against the preparer (`canPrepare111`/`canPost111`
  L26441–26442).
- c-29 b: no cheque printing.

---

## 2.1 R-1. A change to an ACTIVO supplier becomes a separate request

**V231**
- `saveEdit` (L27128): on an ACTIVO supplier, the whole form is pushed to `ENT.supplierChanges137` as a request in
  PENDIENTE_VALIDACION. The supplier stays ACTIVO and keeps its old data. Audit: `PROVEEDOR_CAMBIO_SOLICITADO`.
- Every field goes through the request, sensitive or not. Editing is refused while a request is pending (L27125, L27128 "Ya existe una
  solicitud pendiente").
- `approve` (L27132): review by `supplier.review`, then authorisation by `supplier.approve`, a third person. The authoriser applies the
  request (`Object.assign(p,r.values)`) after re-checking the NIT. A pending request reserves its NIT (L27127).

**Ours**
- **BR-SUP-001 (Confirmed: user, 2026-11-20, 2026-11-21, 2026-11-23 and 2026-11-24):** «Changing a supplier's NIT, bank details (bank,
  account type, account number, beneficiary), payment method, credit limit, credit days, ISR regime, ISR withholding mode, "ISR pagado
  directamente", IVA regime, payables account or IVA credit account, or switching on "datos bancarios verificados" or "perfil fiscal
  verificado" (switching one off is saved in place), starts a new approval round: the supplier goes to PENDIENTE_VALIDACION, so an ACTIVO
  supplier leaves ACTIVO until it is approved again, and a change during a round restarts it. […] Any other change is saved in place,
  except on a RECHAZADO supplier, where every save resubmits it.»
- **BR-PAY-014 (Draft):** «a supplier back in approval after a sensitive change […] is not paid until it is approved again, and its pending
  payments wait or are rejected.»
- Decided at c-01 (conflict #5). V231's request model was not among that card's options.

**Options**
- **a) Ours stands.** A sensitive change takes the supplier out of ACTIVO. Its orders, invoices, DTE rows and payments stop until two
  people approve it again. Nothing is rebuilt.
- **b) V231 in full.** Every change, even a phone number, is a request, and the supplier stays ACTIVO on its approved data.
  - Reverses BR-SUP-001 and loosens BR-SUP-003.
  - Adds review work for harmless fields.
- **c) A hybrid.** Only the sensitive fields of BR-SUP-001 go through a request. The supplier stays ACTIVO and every posting and payment
  uses its approved data until the authoriser applies the request. Other fields are saved in place, as today.
  - No unapproved value is ever used, as in ours.
  - One difference remains: while a bank-details change waits, the supplier can still be paid to the **old** account. Ours stops it. That
    matters when the change was asked because the old account is compromised.
  - BR-PAY-020's payee fingerprint keeps a payment prepared on the old bank details from being approved after the change is applied.
  - Cost: a new table and endpoints in `partners`, and UC-SUP-004 rewritten.

**Recommendation: a.** The rule was confirmed on four dates, and two security reviews added fields to it.

V231 does give one concrete reason to reconsider. Under ours, a bank-account change stops the supplier's invoices and payments until two
people re-approve it, and BR-PAY-014 says its pending payments "wait or are rejected". If that stop is a real pain for ASTRA, **c** is the
variant to choose: it removes the stop, at the cost of the old account staying payable while the change waits. b adds work for no
control.

**What it changes**
- a: nothing.
- c, on T-SUP:
  - a new `supplier_change_request` (tenant, RLS) under `partners.sup` (`backend/modules/partners/src/main/kotlin/com/bbacore/partners/sup/SupplierService.kt`);
  - UC-SUP-004 rewritten, with new UC-SUP ids (T3 holds UC-SUP-010..019; reserve UC-SUP-020..029 for T-SUP);
  - BR-SUP-001 and BR-SUP-003 revised (Confirmed: the user's word recorded), BR-SUP-009 (the marks move with the request), and BR-PAY-014
    ("back in approval" no longer happens);
  - the supplier trigger of `db/migrations/V20261121100100__sup_supplier.sql`;
  - the web's `web/projects/areas/partners/src/suppliers/supplier-dialog.ts` and `approvals-page.ts`.
- No 14x list changes either way.

**Same pattern for customers: R-2, round 5.**

---

## 2.2 R-3. Numbering of every new code type (one answer for rounds 2, 3, 4, 5 and 6)

**V231** (no year anywhere)
- Suppliers `PL-000001` / `PE-000001`, one counter per type (`nextCode` L27126). Demo codes are rewritten on every save
  (`bba144Normalize` L17121; not ported, bucket 1).
- Third parties `TE-NNNNNN` (L27178).
- Import liquidation `LIQ-NNNNNN` (L23767). The same act also takes a `CMP` number for the invoice it records (same line,
  `correlativo('COMPRA','CMP')`).
- Electronic payments: internal numbers `ACH-`/`TRF-`/`SAT-NNNNNN`, read-only (`prefix152` L26472, `ensureElectronic152` L26476). Cheques
  stay typed.
- Stock adjustments `AJI` (L27680, round 6); price batches `MP-000001` (L22525, L6959, round 4).
- Associate customers `CL-SAP-` followed by the payroll system's employee code (L28099, round 5). The pattern only; no code is copied
  here.

**Ours**
- **BR-NUM-002 (Confirmed: user, 2026-11-18):** «Every numbered document and code takes `TIPO-YYYY-NNNNNN` from its own counter per tenant,
  type and year, like the journal (BR-NUM-001): six digits, restarting at 1 each year. The types are VTA, REC, CMP, GAS, PAG, CAJ, OC,
  TRA, NCV, NDV, COT and AF for documents, PRV for suppliers, SAT for suppliers created by a SAT import and CLI for customers.»
- Widened by the user: CLI (2026-11-24), COT (2026-12-07), and PSA (SAT payment) and DEP (depreciation entry) on 2026-12-07
  (`v136-parity-plan.md:351`).
- The one exception is BR-INV-018: product codes `CLASS-FAMILY-NNNNN`, no year (user, 2026-12-03).
- Counters are keyed by type and year, shared between journal types (BR-NUM-001: DI, AJ, AP, RV, CI, VE, CO, IN, EG, TB) and document
  types. That is why slice 19 could not use AF as an entry type. A new type must collide with neither list.

**Options**
- **a) Every new type joins BR-NUM-002 with its year. A V231 number that duplicates one we already have is not added:**

  | V231 | Ours | Why |
  |---|---|---|
  | `PL-`/`PE-` | `PRV-YYYY-NNNNNN` for both; the type is an attribute (2.6) | a supplier already has its code; a code never changes, so it must not encode a type |
  | `TE-` | `TE-YYYY-NNNNNN`, if 2.3 is in | a new master |
  | `LIQ-` | none: the liquidation is the supplier invoice, `CMP-YYYY` (round 3, N-11) | V231 itself takes a CMP in the same act |
  | `ACH-`/`TRF-`/`SAT-` | none: the payment's `PAG-YYYY`, and `PSA-YYYY` for SAT | these are references, not documents (2.5). `SAT` is already a BR-NUM-002 type, so V231's `SAT-` would collide |
  | `AJI` | `AJI-YYYY-NNNNNN`, if round 6 takes adjustments | a new document |
  | `MP-` | `MP-YYYY-NNNNNN`, if round 4 takes batch publishing | a new document |
  | `CL-SAP-<code>` | `CLI-YYYY-NNNNNN`, with the payroll employee code as an attribute | an outside identifier is never put inside a code |
  | (V231 `EM-`, L26448) | `EMP-YYYY-NNNNNN` for 14b's employee record | the master V231 assumes |

- **b) Master-data codes without a year** (PL/PE, TE, EM), as BR-INV-018, and documents with a year. This is a second exception to a
  Confirmed rule.
- **c) V231 throughout:** no year anywhere. This reverses BR-NUM-002 and every built series.

**Recommendation: a.** It keeps the Confirmed rule and the user's three widenings in one shape. It adds only the types that are
genuinely new. Each is added to BR-NUM-002's statement when its slice is approved, as COT and PSA were. None of the proposed names (TE,
EMP, AJI, MP) collides with BR-NUM-001's types.

**What it changes**
- BR-NUM-002: new types listed per slice.
  - TE and EMP in 14b. 14-split's "Id budget" already counts the employee record; the type was not named.
  - AJI in 17, MP in T-PRICE.
- No built code changes under a.
- 14a: unchanged; PSA is already approved.

---

## 2.3 N-8 and R-22. Authorised third parties as payees

**V231**
- **Master** `te141` (L27171–27188), in "Cuentas por pagar → Terceros autorizados".
  - Fields: name, DPI, phone, email, the responsible partner (PL, PE, EM or CL), and a required proof, a PDF or image of at most 512 KB
    (`readFile` L27172).
  - It has **no bank details** (`form` L27177).
  - The identifier is unique among the parties that are not rejected (L27178). Created with `supplier.create`.
- **Approval:** `supplier.approve` by a person other than its creator (`altThird145` L27164, `rejectThird` L27180). Inactivated with
  `supplier.block` (L27181). A demo self-approval exists for user `bba` (L27159; bucket 1, not ported).
- **Payment:** `commit111` (L26854) takes `d.third141` and checks only that the party is active, approved and tied to the partner.
  - It stamps `op.third141` with `policy149:'MAESTRO_AUTORIZADO'` and audits `PAGO_TERCERO_MAESTRO_AUTORIZADO` (L26865). The invoice
    and the entry stay in the partner's name.
  - The screen says the new payments "no requieren una segunda autorización contable" (L27176). The per-payment requests of V145
    (`requireApproval` L27186) are kept as history only.

**Ours**
- **BR-PAY-006 (Draft):** «A supplier payment pays one supplier of the company, in quetzales (GTQ) […]»
- **BR-PAY-020 (Draft):** «A supplier payment keeps, from its preparation, a fingerprint of its payee as the payment's page shows it (the
  beneficiary, or the supplier's legal name when it has none; the bank; the account type; the account number), and is approved only while
  the supplier's current payee has the same fingerprint, read under the supplier's lock; otherwise it stays pending, to be rejected and
  prepared again.»
- c-31 a (employees and customers as payees) does not cover third parties. c-29 b: no cheque printing; the cheque number is typed.
- 14-split, 14b: "Payees beyond suppliers (c-31 a)", with the employee record "in `partners` as a **third party kind**". That wording
  clashes with V231's "tercero autorizado". Name the employee kind "empleado" in 14b.

**Options**
- **a) Out.** A payment goes only to its partner's own payee.
- **b) In, with our controls.** A master of authorised third parties, created by one person and approved by another (BR-APR-002), with
  the proof stored through ADR-0019.
  - A third party can be named only on a CHEQUE payment: it has no bank details, as in V231.
  - The payment keeps BR-PAY-017's approval by another person.
  - BR-PAY-020's fingerprint gains the third party's name and identifier, so a party changed or inactivated after preparation blocks the
    approval.
- **c) V231 in full.** Approved once in the master, no approval per payment. Our payments still keep BR-PAY-017, so this differs from b
  only in the fingerprint and the method limit.

**Recommendation: b, if ASTRA needs it.** A third party changes who may cash a cheque, which is a classic diversion path. So it gets a
second person once, at the master, and the payment keeps its own approval. If no real case exists (an agent or a relative collecting
for a supplier), choose **a**, "later".

**What it changes** (b)
- **14b** gains it beside the employee and customer payees.
  - `partners` gets an `authorised_third_party` table with its approval subject and ids beyond UC-SUP-019.
  - `supplier_payment` gets `third_party_id`; the fingerprint is extended.
  - New rules in T3's range: BR-SUP-014.. and BR-PAY-029...
- Revised: BR-PAY-006 and BR-PAY-020; BR-APR-001 gets a new subject (ADR-0017 amendment).
- ADR-0019 gets a new purpose (the proof); see 2.4 on PDF.
- Built code touched: `purchasing/pay/SupplierPaymentService.kt` and the payee migration
  `db/migrations/V20261124100000__pay_cheque_number_payee.sql` (the fingerprint).

---

## 2.4 N-14. The supplier's "Documentos" and "DTE SAT recibidos" tabs

**V231**
- Tabs (L27103): General, Contacto y crédito, Fiscal, Contabilidad, Compras, **DTE SAT recibidos**, Estado de cuenta, **Documentos**.
- **Documentos** (`docsPanel` L27137, `upload` L27139):
  - a free name per file (RTU, patente, nombramiento, DPI…);
  - PDF, PNG, JPEG, WebP, DOC(X) and XLS(X), at most 25 MB, stored in the browser's IndexedDB;
  - audit `PROVEEDOR_DOCUMENTO_ADJUNTADO`;
  - upload with `supplier.edit` or `supplier.create`; removal needs both `supplier.edit` and `supplier.block` (L27141).
- **DTE SAT recibidos** (L27109, `case'sat160'`): a read of the central DTE base by the supplier's NIT (`dtesForNit160` L22118). It shows
  date, series and number, total, state and the accounting link, with the note "no deben contabilizarse nuevamente. Para pagar saldos,
  use Tesorería".

**Ours**
- The supplier page (UC-SUP-002) has no documents tab and no received-DTE tab. The statement of account is UC-PAY-030 (slice 15a).
- The file store is ADR-0019 (slice 12a-3). Its confirm step checks the type signature of **JPEG, PNG and WebP only**.
- Received DTEs are UC-INT-001..006, listed by batch, not by supplier.
- BR-SUP-006 asks for "legal documents" as a qualification mark, without the files.

**Options**
- **a) Both tabs in.**
  - Documents through ADR-0019 with a `partners` policy: PDF, JPEG, PNG and WebP, at most 10 MB.
  - The DTE tab is a read served by `integrations` and filtered by the supplier's NIT.
- **b) As a, but with V231's office files and 25 MB.** A DOCX or XLSX is a ZIP container: its signature cannot be told from any other
  ZIP, so the confirm cannot check what it stores.
- **c) Later.**

**Recommendation: a.** The documents back BR-SUP-006's qualification marks with evidence, and the DTE tab is a cheap read. PDF needs one
more signature (`%PDF-`) in ADR-0019's confirm. Office files would need an ADR-0019 amendment for little gain: a scan as PDF does the
job.

**What it changes**
- **T-SUP:**
  - new UC-SUP ids for list, upload, confirm, open and remove a document;
  - one `integrations` read, `GET /api/v1/received-dtes?nit=` (a new UC-INT id). `partners` cannot read `integrations`
    (`backend/CLAUDE.md` "Modules"), so the web composes the tab from the owner's endpoint;
  - ADR-0019 gets the PDF signature, recorded as an amendment note.
- Built: `platform.api.files.FileStorage`; the web's `supplier-page.ts`.
- Removal: as V231, `supplier.edit` and `supplier.block` together, audited. The file is evidence, so removing it needs more than adding
  it.
- No 14x change.

---

## 2.5 R-23. The internal number, and the bank's reference after posting

**V231**
- **Internal number.** For ACH, TRANSFERENCIA, ELECTRONICO and BANCA_SAT the operation gets `ACH-`/`TRF-`/`SAT-NNNNNN`, read-only and
  unique across operations and bank references (`electronic152` L26460, `prefix152` L26472, `ensureElectronic152` L26476; the error at
  L26649). A cheque keeps its typed number, with "Proponer siguiente cheque" (L26477).
- **Bank reference and lot after posting** (`saveBankEvidence152` L26880), entered by Contabilidad (`canPost111`):
  - at most 120 characters;
  - unique per bank account among operations and book items;
  - changeable until the movement is reconciled, then refused ("Movimiento conciliado: no cambie la referencia…");
  - BancaSAT's reference is part of the original record and cannot change;
  - audit `ACTUALIZAR REFERENCIA BANCARIA` with old and new values;
  - the reconciliation reads it (`refsFor` L26299, L26305; N-15 in round 3).

**Ours**
- **BR-PAY-006 (Draft):** «with a reference of 1 to 40 letters, digits, dashes, slashes and spaces, entered when it is prepared (the cheque
  number for a cheque; for the other methods the bank's reference of the transfer, loaded at the bank and awaiting release)».
- **BR-PAY-016 (Draft):** «Among the supplier payments of one bank account that are not RECHAZADO (pending, posted or voided), a cheque
  number, compared without its leading zeros ("0123" is "123"), is unique; the references of the other methods keep their format (BR-PAY-006)
  and need not be unique.»
- **c-82 c:** «Como b, pero un cheque propio anulado conserva su número — Como hoy en los pagos.» Its b was «Por cuenta y tipo de
  comprobante; los anulados la liberan»; its a (declined) was V231's «La misma referencia en la misma cuenta, en cualquier documento».
- Built: `supplier_payment.reference` is `NOT NULL` and frozen by the payment's guard
  (`db/migrations/V20261123160200__pay_supplier_payment.sql:53`, `:175–179`). UC-TRE-022 scores pairs on «the line's and the item's
  `bankReference` or entry reference».

**The point.** V231's `ACH-`/`TRF-` number is what our `PAG-YYYY-NNNNNN` already is: an internal number taken at preparation. So the
real question is only **when the bank's reference is known.** Our rule assumes the transfer is loaded at the bank before approval. V231
assumes the bank acts after the posting.

**Options**
- **a) Ours stands.** The bank's reference is typed at preparation, for every method.
- **b) V231.** No reference at preparation for electronic methods. Contabilidad types the bank's reference and lot after posting.
- **c) Both paths.**
  - A cheque's number stays required at preparation (BR-PAY-016).
  - For ACH and ELECTRONICO the reference is optional at preparation and may be completed after posting by a holder of a new
    permission, with the lot.
  - The reference is unique per bank account and kind of voucher (c-82 c, 14b's registry).
  - It can be changed, audited, until the payment is first matched in a reconciliation; then it is frozen, as V231 does.
  - The same mechanism carries the BancaSAT reference of a payment to SAT (round 3, N-9).

**Recommendation: c.** It fits both ways a bank works, keeps cheques as they are, and gives UC-TRE-022 the real reference (N-15). Ask ASTRA
which way their banking portal works. If the transfer is always loaded before approval, a suffices.

**What it changes**
- **14b:** BR-PAY-006 revised (the reference optional for ACH and ELECTRONICO).
  - `supplier_payment.reference` becomes nullable for those methods, with a new `bank_lot`.
  - The guard lets the two be written once posted, until matched.
  - A new endpoint `PATCH /api/v1/supplier-payments/{id}/bank-reference` (a UC-PAY id in T3's range) and a permission.
  - 14b's registry of c-82 c (one reference per bank account and voucher kind) covers the late reference.
- `treasury.api.BookItemDetails` (purchasing's `PaymentBookItems.kt`) answers the late reference.
- **14a:** `sat_payment.reference` (BancaSAT's number, "1 to 40") is required at preparation in the approved list. Under c, it follows the
  same late path, because the BancaSAT number exists only after paying (round 3, R-8 and N-9). This changes 14a's approved list; the user
  decides it here.
- Built: `SupplierPaymentService.kt`, the guard migration above, `web/projects/areas/purchasing/src/payments`.

---

## 2.6 PL/PE types and the binding of 211010105

**V231**
- `tipoProveedor137` PL or PE (`formData` L27127):
  - a PL must be in Guatemala, a PE must not;
  - the type is fixed once created (`let t=p?type(p):v('bpType')`);
  - choosing PE pre-fills ISR NO_RESIDENTE, IVA NO_APLICA and 211010105 (L27125).
- Accounts (L27127):
  - the payables account must be a posting account under `21101`;
  - **a PE must use 211010105** "Proveedores Importaciones" (chart L19909) when it is a posting account;
  - a PL may not use it.
- Imports post the merchandise invoice to 211010105 and other import documents to 211010102 (`IMP98_FOREIGN` L23361; L23121, L23740).
- `BBA136Partners` exposes PL/PE to treasury and the journal (L27144).

**Ours**
- c-38 a (2026-12-01 review): «foreign suppliers by country and foreign tax id». Planned for 16 (V136 plan row 16).
- **BR-SUP-010 (Draft):** «A supplier's own payables account is the account the system role `SUPPLIERS` names or a posting account with
  the same parent (in the V41 chart, group 2110101)». 211010105 is in 2110101 (the demo seeds mark it a SUPPLIER account, `db/seeds/130_demo_account_partner_kinds.sql:30`), so today any supplier may name
  it.
- BR-SUP-008: ISR regime NO_RESIDENTE exists. BR-PAY-010 still refuses it until 16 (14a list, "BR-PAY-010 (revised, narrowed)").

**Options**
- **a) V231 as is.** A PL/PE type, the 211010105 binding typed into the check.
- **b) The type is an attribute** (`origin` LOCAL / EXTERIOR) of the supplier, with the country (c-38 a), fixed after creation.
  - A new system role, `SUPPLIERS_FOREIGN` (or `IMPORTS_PAYABLE`), names 211010105.
  - An EXTERIOR supplier's payables account is that role's account; a LOCAL one may not name it.
  - BR-SUP-010 extended: no account hard-coded, as BR-COA-007 does for every other role.
- **c) No type.** The country alone decides, and any supplier may name 211010105.

**Recommendation: b.** It is V231's control without a hard-coded account, and it gives slice 16 the account its import documents need.

**Accountant:** confirm that 211010105 is the payables account for every foreign supplier, including foreign services that are not
imports. Built marked provisional until answered (as a-42).

**What it changes**
- **T-SUP:**
  - the supplier gains `origin` and `country` (with 2.7);
  - BR-SUP-010 revised, a new role in BR-COA-007's list and its seed (`db/seeds/070_demo_system_accounts.sql`);
  - `JdbcSupplierAccounts.kt`;
  - the supplier dialog's PE pre-fill.
- **16:** imports use the role. NO_RESIDENTE stays refused by BR-PAY-010 until 16 decides the withholding (a-41 a: none on foreign goods).
- No 14x change.

---

## 2.7 BR-SUP-007. The foreign supplier's identifier, unique per country

**V231** (`formData` L27127, re-checked at authorisation L27132)
- A PL's NIT is unique among all the company's suppliers.
- A PE's identifier is unique only within its country.
- An identifier named by a pending change request is reserved.

**Ours**
- **BR-SUP-007 (Draft):** «A supplier's NIT is required and unique among suppliers, ignoring case, punctuation and leading zeros (stored as
  digits with an optional final `K`, without leading zeros).»
- Database: `supplier_nit_ck` and the unique `(tenant_id, nit)`.
- c-38 a: foreign suppliers by country and foreign tax id.

**Options**
- **a) As c-38 a and V231.**
  - Guatemalan suppliers keep BR-SUP-007 as is.
  - A foreign supplier has a `foreign_tax_id` (its own format: letters, digits and dashes, normalised without punctuation), unique per
    `(tenant, country, foreign_tax_id)`.
  - Its NIT is empty, so `supplier_nit_ck` applies to Guatemalan suppliers only.
- **b) A generic NIT ("CF" or a placeholder) for every foreign supplier.** This was declined at c-38 (option b).
- **c) Unique across all countries.**

**Recommendation: a.** It is what the user chose at c-38 a and what V231 does. The reservation by a pending request matters only if
2.1 is c.

**What it changes**
- **16** (or T-SUP, if 2.6 runs first): BR-SUP-007 revised (Draft, no user conflict); a migration on `supplier` (a partial unique index,
  the check per origin).
- Readers of the NIT are touched:
  - `partners.api.Suppliers.byNits` and UC-INT-003's match by NIT: SAT's DTEs carry Guatemalan NITs only, so a foreign supplier is never
    matched;
  - the purchases book (UC-REP-001) copies the identifier.

---

## 2.8 BR-SUP-008. A new supplier's defaults

**V231** (`defaults` L27123)
- 0 credit days, GTQ, **CHEQUE**, account type MONETARIA.
- Payables 211010101, ISR withheld 211020204.
- Usual purchase INVENTARIO, ISR withholding NO_APLICA.
- **ISR and IVA regimes empty** ("Por verificar", L27100), so the capturer must choose them.

**Ours**
- **BR-SUP-008 (Draft):** «A new supplier defaults to 30 credit days, GTQ and payment by transfer; its IVA regime is one of GENERAL_12,
  PEQUENO or EXENTO, its ISR regime one of UTILIDADES, OPCIONAL_SIMPLIFICADO, PEQUENO, EXENTO, NO_RESIDENTE or OTRO, and ISR withholding is
  automatic only for OPCIONAL_SIMPLIFICADO.»
- UC-SUP-003 defaults: `creditDays` 30, `paymentMethod` `TRANSFERENCIA`, `isrRegime` `UTILIDADES`, `vatRegime` `GENERAL_12`,
  `usualPurchaseType` `INVENTARIO` (`UseCase-SUP.md:422`).
- Accounts empty mean the role's account (BR-SUP-006). The ISR withheld account is empty or the role's, 211020204 (14a Decision 7, a-01 c).
- **c-83 b:** «Los mismos, con BancaSAT solo para pagos a SAT». 14-split reads it as cheque, electrónico, ACH, and «transferencia only on
  payments already recorded». **A TRANSFERENCIA default would offer a method 14b closes.**

**Options**
- **a) Ours stands** (30 days, TRANSFERENCIA, regimes pre-filled). Once 14b lands, the method default must change anyway.
- **b) Change the defaults to CHEQUE and 0 credit days, and leave both regimes empty** so they must be chosen. Accounts stay empty (the
  roles'). ACH would be the alternative default, but it needs verified bank details before the first payment.
- **c) V231 as is,** including its typed account codes. This conflicts with BR-SUP-006's "empty means the role".

**Recommendation: b.**
- c-83 b rules out TRANSFERENCIA as a default. CHEQUE, ACH and ELECTRONICO remain; CHEQUE is V231's, and the only method that needs no
  verified bank details (BR-PAY-015, BR-SUP-006), so a new supplier can be paid as soon as it is approved.
- 0 days makes credit an explicit, approved term. Credit days are already sensitive under BR-SUP-001.
- Empty regimes stop a supplier from silently being UTILIDADES/GENERAL_12, which decides its IVA credit and ISR withholding (BR-PAY-008,
  BR-PAY-025).
- The accounts stay ours: no hard-coded code.

**What it changes**
- **T-SUP:**
  - BR-SUP-008 revised (Draft);
  - UC-SUP-003's defaults; `isrRegime` and `vatRegime` become required in the body with no default (a `REQUIRED` field code);
  - `SupplierService.kt`, `supplier-dialog.ts`;
  - the demo seeds that create suppliers.
- **14b:** its method list then needs no migration of defaults.

---

## 2.9 Inactivation refusals: open orders and open imports

**V231** (`inactivate` L27134), with `supplier.block` and a reason. It refuses when:
- the balance is above 0;
- an order is not FACTURADA, CANCELADA, ANULADA or CERRADA;
- an import is not closed, cancelled or voided;
- a change request is pending.
It sets INACTIVO only.

**Ours**
- **BR-SUP-002 (Draft):** «A supplier with an outstanding payables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to
  do either.»
- UC-SUP-008 E5 `SUP_HAS_BALANCE` asks `partners.api.SupplierHolds`, implemented by purchasing's `SupplierBalances.kt`.
- A pending change already refuses: the supplier is not ACTIVO (UC-SUP-008 E3).

**Options**
- **a) Add the open orders now and the open imports with 16,** both through `SupplierHolds` (a new code, `SUP_HAS_OPEN_ORDERS`; later
  `SUP_HAS_OPEN_IMPORTS`).
- **b) Balance only,** as today. An open order of an INACTIVO supplier cannot be invoiced anyway (BR-PAY-001, through BR-SUP-003), so it hangs until cancelled.
- **c) Warn, don't refuse.**

**Recommendation: a.** An inactivation that strands a live order or import file is a mistake to catch before it happens. The hold
interface already exists.

**What it changes**
- **T-SUP:** BR-SUP-002 revised (Draft).
  - UC-SUP-008 gains an error flow; `SupplierHolds` gains open orders (purchasing's `pur` reads `purchase_order` by status).
  - `ERROR_CODES.md` (SUP); the web's `deactivate-dialog.ts`.
- **16:** the imports hold.
- A BLOQUEADO block (BR-SUP-005) is refused the same way, since a block is also a stop.

---

## Summary of changes to the approved 14 lists (if every recommendation is taken)

- **14a** (approved): `sat_payment.reference` is filled after payment rather than at preparation (2.5 c). Nothing else.
- **14b:**
  - third parties (2.3 b);
  - the late bank reference and lot (2.5 c), inside its c-82 c registry;
  - the employee kind named "empleado", not "third party" (2.3);
  - BR-NUM-002 types TE and EMP (2.2).
- **14c..14g:** no change from this round.
- **16** (no list yet): PL/PE origin and 211010105 role (2.6), foreign tax id per country (2.7), imports hold (2.9).
- **T-SUP** (new rework slice): 2.1 only if c, 2.4, 2.6, 2.8, 2.9.
