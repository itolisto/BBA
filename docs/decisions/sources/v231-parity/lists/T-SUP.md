# T-SUP use-case list: the suppliers rework (draft for approval, 2026-12-08)

T-SUP reworks the built suppliers (`partners.sup`, UC-SUP-001..009) to V231's `#bp137` and `#te141` workspaces, by the user's answers
of round 2 (`v231-parity/answers-2026-12-08.md:46-55`).
- **Kept as ours (R-1 a).** BR-SUP-001 stands, so there is no change request.
- **Numbering (R-3 a).** Codes stay `PRV`. The authorised third party takes the new type `TE`.
- **Origin (2.6 b).** A supplier gains an origin, LOCAL or EXTERIOR, fixed at creation. A new system role names 211010105 as the
  foreign suppliers' payables account.
- **Foreign tax id (2.7 a).** A foreign supplier carries a foreign tax id, unique per country.
- **Defaults (2.8 b).** A new supplier defaults to CHEQUE and 0 credit days, with both regimes left empty.
- **Inactivation (2.9 a).** It is refused while the supplier has open orders; open imports join with 16.
- **New tabs (N-14 a).** A "Documentos" tab holds PDF, JPEG, PNG and WebP files up to 10 MB, and ADR-0019's confirm gains the `%PDF-`
  signature. A "DTE SAT recibidos" tab is added.
- **Third parties (N-8/R-22 b).** A master of authorised third parties, approved by another person. **Confirm with the client that ASTRA
  has a real case** (an agent or relative collecting a cheque for a supplier) before stage 4 is built. The payment side (cheque only, and
  the payee fingerprint gains the party) belongs to T3's 14b: `14-v231.md`.

Out of scope: the navy-workspace style (1i) and the "Cuentas por pagar" menu group (1g) belong to T-UI. T-SUP's screens adopt them when
T-UI's components exist.

**Provisional, to confirm:**
- 211010105 as the payables account of every foreign supplier, foreign services included (accountant).
- An EXTERIOR supplier's IVA regime `NO_APLICA` (new) and ISR regime NO_RESIDENTE or OTRO (accountant).

**Ids (T-SUP range, proposed and to be confirmed by the orchestrator):**
- Taken: UC-SUP-020..031, BR-SUP-020..022, and UC-INT-008. UC-INT-008 is in T7's INT range, and 23c keeps UC-INT-007 and BR-INT-008.
- Spare: UC-SUP-032..039 and BR-SUP-023..029.
- Not touched: T3's UC-SUP-010..019 and BR-SUP-011..019, which stay for 14b's employee record.

## Entities (owner `partners` unless named)
- **`supplier` gains columns:**
  - `origin` (`LOCAL`, `EXTERIOR`; backfill `LOCAL`; frozen by the supplier trigger);
  - `country` (ISO 3166 alpha-2; `GT` for LOCAL, never `GT` for EXTERIOR);
  - `foreign_tax_id` (1 to 30 letters, digits and dashes, stored upper case without punctuation).
- **`supplier` constraint changes:**
  - `nit` becomes nullable;
  - a new check: `(origin = 'LOCAL') = (nit IS NOT NULL)` and `(origin = 'EXTERIOR') = (foreign_tax_id IS NOT NULL)`;
  - `supplier_nit_uq` stays (NULLs never collide);
  - a new `UNIQUE (tenant_id, country, foreign_tax_id)`.
  - `db/migrations/V20261121100100__sup_supplier.sql:21,67`.
- **`supplier.iva_regime` gains `NO_APLICA`,** allowed only on EXTERIOR suppliers.
- **The defaults (BR-SUP-008 revised)** are in the service and the column defaults: `payment_method` CHEQUE, `credit_days` 0, and no
  regime default.
- **`supplier_document` (new; tenant, RLS):**
  - columns: `supplier_id`, `file_id` (to `stored_file`), `name` (1 to 100), `content_type`, `size`, and the standard columns;
  - the removal columns: `removed_at`, `removed_by`, `removed_reason` (1 to 500).
  - A removed row stays and its file becomes `RELEASED` (ADR-0019 "Release").
  - At most 30 live documents per supplier, checked under the supplier's lock.
- **`authorised_third_party` (new; tenant, RLS):**
  - the record: `number` `TE-YYYY-NNNNNN`, `supplier_id` (the responsible partner; 14b adds the employee kind), `name` (1 to 200),
    `dpi` (13 digits), optional `phone` and `email`;
  - the proof: `proof_file_id`;
  - the state: `status` (`PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`), `current_round_id`, the reasons, and the standard
    columns.
  - Its data never changes after the request. A correction is a new request, which keeps 14b's fingerprint simple.
  - The DPI is unique among parties that are not RECHAZADO: a partial unique index.
  - The guard ties the status to the round, as `supplier_payment_guard` does.
- **`ledger`:** a new system role `SUPPLIERS_FOREIGN`.
  - It is added to `system_account`'s role check. That is a whole-constraint migration: regenerate it from main's live text at rebase,
    per the V136 plan §5c.
  - The demo seed names 211010105 for it (`db/seeds/070_demo_system_accounts.sql:39`).
- **`approval`:** a new subject `THIRD_PARTY` with one step. It needs an ADR-0017 amendment (number assigned at merge), and
  `PartnerApprovalPlans` gains it.
- **`platform`:** `FileStorage`'s confirm recognises `%PDF-` (the first 5 bytes). This is an ADR-0019 amendment (below).
- **`purchasing` implements `SupplierHolds.openOrders`:**
  - orders in BORRADOR, PENDIENTE_REVISION or PENDIENTE_AUTORIZACION;
  - orders APROBADA with a pending amount above 0;
  - orders with a pending revision;
  - the invoices of an order waiting for authorisation (BR-PAY-021).

## Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-001/002 (rev.) | Show and filter `origin`, `country`, `foreignTaxId`; list filter `origin` | unchanged | `supplier.read` | BR-SUP-022 |
| UC-SUP-003 (rev.) | New defaults; `isrRegime` and `vatRegime` required with no default (`REQUIRED`); origin, country, foreign tax id | unchanged | `supplier.create` | BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-SUP-022 |
| UC-SUP-004 (rev.) | `origin` refused once created (`IMMUTABLE`); foreign tax id and country per Decision 1 | unchanged | `supplier.update` | BR-SUP-001, BR-SUP-009, BR-SUP-022 |
| UC-SUP-008 (rev.) | New E: `SUP_HAS_OPEN_ORDERS` 409 (`orders`, `waitingInvoices`), for INACTIVO and BLOQUEADO alike | unchanged | `supplier.block` | BR-SUP-002 |
| UC-SUP-020 | List a supplier's documents, each with a 15-minute download link | GET /api/v1/suppliers/{id}/documents | `supplier.read` | BR-SUP-020 |
| UC-SUP-021 | Ask to upload a document | POST /api/v1/suppliers/{id}/documents/uploads | `supplier.update` | BR-SUP-020 |
| UC-SUP-022 | Attach it, with its name (the confirm) | POST /api/v1/suppliers/{id}/documents | `supplier.update` | BR-SUP-020 |
| UC-SUP-023 | Remove a document, with a reason | POST /api/v1/suppliers/{id}/documents/{docId}/remove (If-Match on the supplier) | `supplier.update` **and** `supplier.block` (a stated exception, as `approve_unlimited`) | BR-SUP-020 |
| UC-SUP-024 | List authorised third parties (status, supplier, q) | GET /api/v1/third-parties | `supplier.read` | BR-SUP-021 |
| UC-SUP-025 | See one, with its proof link and round | GET /api/v1/third-parties/{id} | `supplier.read` | BR-SUP-021 |
| UC-SUP-026 | Request a third party | POST /api/v1/third-parties (Idempotency-Key) | `supplier.create` | BR-SUP-021, BR-NUM-002 |
| UC-SUP-027 | Ask to upload its proof (while pending, by its requester) | POST /api/v1/third-parties/{id}/proof/uploads | `supplier.create` | BR-SUP-021 |
| UC-SUP-028 | Attach the proof | PUT /api/v1/third-parties/{id}/proof (If-Match) | `supplier.create` | BR-SUP-021 |
| UC-SUP-029 | Approve it (not its requester; proof attached; supplier ACTIVO) | POST /api/v1/third-parties/{id}/approve (If-Match) | `supplier.approve` | BR-SUP-021, BR-APR-002 |
| UC-SUP-030 | Reject it, with a reason | POST /api/v1/third-parties/{id}/reject (If-Match) | `supplier.approve` | BR-SUP-021, BR-APR-002 |
| UC-SUP-031 | Inactivate it, with a reason (terminal) | POST /api/v1/third-parties/{id}/deactivate (If-Match) | `supplier.block` | BR-SUP-021 |
| UC-INT-008 | List the received DTEs of one NIT across batches, each with its analysis state (BR-INT-004) and linked invoice; filter `status`, dates | GET /api/v1/received-dtes?nit= | `dte_import.read` | BR-INT-004 |
| UC-PAY-003 (rev.) | An EXTERIOR supplier's invoice is refused until 16 (`PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` 422); the payables account resolves by origin | unchanged | unchanged | BR-SUP-010, BR-PAY-010 |
| UC-APR-001 (rev.) | The plans screen shows `THIRD_PARTY` | unchanged | `approval_plan.read` | BR-APR-001 |

UC-INT-008 also serves 14b's A4 picker (N-13; `14-v231.md`). `partners` cannot read `integrations`, so the web composes the tab from this
endpoint (round 2, 2.4).

## Rules
**Revised Draft rules:**
- **BR-SUP-002 (Draft).**
  - Today: «A supplier with an outstanding payables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to do
    either.»
  - Added: a supplier with open orders, as listed in Entities, is not made INACTIVO or BLOQUEADO either (2.9 a). Open imports are added
    by 16.
- **BR-SUP-007 (Draft).**
  - Today: «A supplier's NIT is required and unique among suppliers, ignoring case, punctuation and leading zeros …».
  - Revised: this holds for LOCAL suppliers. An EXTERIOR supplier has no NIT and a foreign tax id unique per country (2.7 a, c-38 a).
- **BR-SUP-008 (Draft), revised (2.8 b):**
  - The current statement: «A new supplier defaults to 30 credit days, GTQ and payment by transfer …».
  - It becomes CHEQUE, 0 days and GTQ, with the ISR and IVA regimes chosen by the capturer (no default).
  - IVA `NO_APLICA` is for EXTERIOR suppliers only.
- **BR-SUP-010 (Draft).**
  - Today: «A supplier's own payables account is the account the system role `SUPPLIERS` names or a posting account with the same
    parent (in the V41 chart, group 2110101) … neither is named by a system role other than its own».
  - An EXTERIOR supplier's payables account is the `SUPPLIERS_FOREIGN` role's account. An empty account means that role at posting.
  - A LOCAL supplier may not name it, which the "no other role's account" clause already does.
  - Re-checked at the invoice's posting.

**New rules:**
- **BR-SUP-020 (new): a supplier's documents (N-14 a).**
  - Types: PDF, JPEG, PNG and WebP, each at most 10 MB.
  - A free name of 1 to 100 characters, at most 30 live documents, attached with `supplier.update`.
  - Removed only with `supplier.update` and `supplier.block`, with a reason. The row is kept.
  - Every attach and remove is audited.
  - A document neither sets nor clears BR-SUP-006's or BR-SUP-009's marks.
- **BR-SUP-021 (new): authorised third parties (N-8/R-22 b).**
  - Content: a name, a DPI unique among the parties that are not rejected, contact details, the responsible supplier, and a required
    proof under BR-SUP-020's policy.
  - Requested with `supplier.create`. Approved or rejected (with a reason) by another person with `supplier.approve` (BR-APR-002). The
    supplier must be ACTIVO and the proof attached.
  - Inactivated with `supplier.block` and a reason. Never changed.
  - No bank details: a party can only be named on a CHEQUE payment (14b's BR-PAY-033).
- **BR-SUP-022 (new): a supplier's origin and country (2.6 b).**
  - LOCAL is in GT with a NIT. EXTERIOR is outside GT with a foreign tax id.
  - The origin is fixed at creation.
  - An EXTERIOR supplier is not invoiced until 16.

**Other registry changes:**
- **BR-COA-007 (Draft).**
  - Today: «A company names, for each system role (cash, bank, receivables, IVA credit, inventory, suppliers, …, ISR withheld), at
    most one account».
  - Gains the role `SUPPLIERS_FOREIGN` (provisional account 211010105).
  - The same constraint is rewritten by 14h, 16, T-INV and 14c, so the merge order matters.
- **BR-APR-001 (Draft).**
  - Today: «Approvable objects (SUPPLIER, CUSTOMER, PO, PAY, JOURNAL, SAT, PAYROLL, ASSET, PERIOD) go through capture, then review, then
    approval».
  - Gains the subject THIRD_PARTY {1}.
- **BR-NUM-002 (Confirmed):** gains the type `TE`, by user decision 2026-12-08 (R-3 a).
- **BR-INT-004:** unchanged; it is read by UC-INT-008.

**Confirmed rules the answers change:** only BR-NUM-002 (TE, R-3 a). BR-SUP-001 and BR-SUP-009 are Confirmed and unchanged unless the
user decides otherwise in Decision 1.

## Design
- **ADR-0019 amendment (advisor first):**
  - The confirm also checks `%PDF-`.
  - A PDF's presigned GET is signed with `response-content-disposition=attachment`, so a browser's PDF viewer never opens it in the
    app's origin. Images stay inline.
  - New purposes: `supplier_document` and `third_party_proof`. Each owner declares its policy.
  - Consequence 48 ("an image type, never HTML") is restated to cover PDF.
- **Lock orders:**
  - Document attach and remove: supplier `FOR NO KEY UPDATE`, then the `stored_file` rows (FileStorage).
  - Third party approve: party, then round, then supplier `FOR SHARE` (ACTIVO).
  - Inactivation: supplier, then `SupplierHolds` (balance, then open orders).
- **`partners.api.ThirdParties` for 14b:** `lock(id)` returns status, supplier id, name and DPI. 14b builds the payment's fingerprint from
  it.
- **Posting (money; advisor before the commit request):** purchasing's payables resolution (BR-PAY-012) reads the supplier's origin:
  - SUPPLIERS for LOCAL;
  - SUPPLIERS_FOREIGN for EXTERIOR, though nothing posts for EXTERIOR suppliers until 16.
- **Readers of a nullable NIT** (round 2, 2.7), each checked in stage 2:
  - `partners.api.Suppliers.byNits` and UC-INT-003's match: SAT's DTEs carry Guatemalan NITs, so a foreign supplier is never matched;
  - the supplier list's `q` search;
  - the purchases book (UC-REP-001), which reads the invoice's copied NIT: no EXTERIOR invoice exists before 16;
  - 12e's `ledger.api.PartnerDirectory.names` (a manual entry's partner shows the foreign tax id instead);
  - 15a's supplier statement header.
- **Local suppliers that already name 211010105:** BR-SUP-010 refuses them at the next save or posting once the role names it. The
  migration lists any it finds. The demo seeds name none (`db/seeds/080_demo_suppliers.sql`).
- **Codes:**
  - SUP: `SUP_HAS_OPEN_ORDERS` 409, `SUP_DOCUMENT_LIMIT` 422 (`max`), `SUP_DOCUMENT_STATUS_INVALID` 409,
    `SUP_THIRD_PARTY_STATUS_INVALID` 409, `SUP_THIRD_PARTY_DPI_DUPLICATE` 409, `SUP_THIRD_PARTY_PROOF_MISSING` 422,
    `SUP_FOREIGN_TAX_ID_DUPLICATE` 409.
  - PAY: `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` 422.
  - Field codes: `IMMUTABLE` on `origin`; `REQUIRED` on the regimes.
- **Audit:**
  - `supplier_document.attach` and `.remove` (WARNING);
  - `third_party.request`, `.approve`, `.reject`, `.deactivate`.
- **Web** (`web/projects/areas/partners/src/suppliers/`):
  - the supplier dialog: origin, country and foreign tax id; EXTERIOR pre-fills IVA `NO_APLICA` and ISR NO_RESIDENTE; regimes shown
    "Por verificar";
  - the supplier page: tabs "Documentos" and "DTE SAT recibidos" (local suppliers, `dte_import.read` only);
  - a new page "Terceros autorizados";
  - `deactivate-dialog.ts`: the new refusal.
  - Menu: "Cuentas por pagar" per T-UI's 1g.
- **Glossary first:** tercero autorizado (`authorisedThirdParty`), proveedor del exterior (`EXTERIOR`), identificación tributaria
  extranjera (`foreignTaxId`), documento del proveedor, DPI.

## Stages (each green on `scripts/verify.sh`; web with `--e2e`)
1. Glossary, rules, use-case text, and the ADR-0017 and ADR-0019 amendments (advisor).
2. Origin, country, foreign tax id, the defaults, `SUPPLIERS_FOREIGN` with the payables resolution, the open-orders hold, and
   UC-PAY-003's refusal. db-reviewer, then the advisor (posting, migration).
3. Documents (platform PDF signature, partners policy, UC-SUP-020..023) and UC-INT-008.
4. Third-party master (UC-SUP-024..031; THIRD_PARTY subject, TE series). **Only after the client confirms a real case.**
5. Web for stages 2 to 4, with e2e.
6. Seeds (the role, one EXTERIOR and one third party in the first company), the parity table in `UseCase-SUP.md`, the architecture
   document (§3.4.3 PDF), and the demo manual.

## Touches the serial core / other tracks
- **No ledger posting or void change.** The `system_account` role constraint and the approval subject constraint are whole-constraint
  migrations, regenerated at rebase.
- **ADR-0017 amendment:** THIRD_PARTY.
- **T3 (14b):** builds the payment side on `ThirdParties.lock` after stage 4. It also reuses UC-INT-008 for the A4 picker.
- **T7 (16):**
  - adds `SUP_HAS_OPEN_IMPORTS` to the same hold;
  - lifts `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` for an import file's documents;
  - uses `SUPPLIERS_FOREIGN`.
- **T-UI:** the navy style and the menu group. T-SUP's web rebases on T-UI's stage that ships the workspace components.
- **23c:** keeps UC-INT-007 and BR-INT-008.
- **Shared files:** ERROR_CODES (SUP, PAY rows), BR-NUM, `openapi.json`. No new permission code.

## Conflicts
None against a Confirmed rule. BR-NUM-002 is widened by the user's word (R-3 a).

## What the user decides at this list
1. **BR-SUP-001 and BR-SUP-009 (both Confirmed).** Do a change of a foreign supplier's foreign tax id or country restart approval and
   clear "perfil fiscal verificado", as a NIT change does?
   - **Recommended: yes**, widening both by your word. They identify the payee as the NIT does. The origin is fixed, so it needs no
     entry.
   - The alternative leaves a foreign supplier's identity editable in place.
2. **Invoices of EXTERIOR suppliers before 16.**
   - **Recommended:** refuse them (`PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`) until 16 brings USD, the foreign document and the purchases-book
     treatment.
   - Alternative: allow GTQ invoices of foreign services now, which needs the purchases book's foreign identifier and a decision on ISR
     NO_RESIDENTE (BR-PAY-010).
3. **Who sees the "DTE SAT recibidos" tab.**
   - **Recommended:** `dte_import.read` (CONTADOR, AUDITOR, ADMIN), as the import screens.
   - Alternative: also `supplier_invoice.read`, which would show buyers the analysis.
   - The same code gates 14b's A4 picker, and TESORERIA holds `payment.prepare` but not `dte_import.read`. If Treasury operates A4,
     TESORERIA also gets `dte_import.read` when 14b ships (`14-v231.md`).

## Accountant flags
- 211010105 for every foreign supplier, foreign services included (round 2, 2.6).
- An EXTERIOR supplier's regimes: IVA `NO_APLICA`, ISR NO_RESIDENTE or OTRO.

## Client
- N-8: a real case of a third party collecting cheques. If there is none, stage 4 and 14b's payment side are dropped ("later").

## V231 parity notes
- V231's codes `PL-`/`PE-`: ours stays `PRV-YYYY` with the origin as an attribute (R-3 a).
- V231's office files (DOC(X), XLS(X)) and its 25 MB limit: not taken (N-14 a).
- V231's third-party proof up to 512 KB: ours uses the documents' policy (PDF and images up to 10 MB).
- V231's change request (`supplierChanges137`) and its NIT reservation are not ported (R-1 a).
- V231's demo self-approval for user `bba` (L27159) is bucket 1, not ported.
- V231 removes a document with edit and block; same here.
- V231's PE pre-fill of 211010105 becomes the role.
