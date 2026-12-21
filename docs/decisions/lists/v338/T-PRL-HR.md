# T-PRL-HR use-case lists (draft for approval, 2026-12-19)

T-PRL-HR (`track/prl-hr-v338`) brings V338's personnel process into the built payroll: the shared slice **PRL-0** (the file columns both payroll tracks read, and the one registration migration of every new approval subject of the V338 build), then **HR-1** Alta, Baja and IGSS suspension as movements of a fortnight authorised with the run, **HR-2** the fortnight's declarations and the "Control de personal" gate, **HR-3** file-change requests in five scopes and return-for-correction of every payroll request, **HR-4** Gerencia's decision board and the personnel annex, **HR-5** "Liquidaciones y finiquitos". Cards: lane P2 (P2-1..P2-9; P2-10 and P2-11 are T-PRL-RUN's) and lane P3's C-L1.

**Driving answers:** V338:Q6 (V338 wins outside the invariants: movements authorised with the run by FIN_GER, file changes in five scopes, drafts and returns), V338:Q7 (labour items provisional with a conflict row: #48 suspension; the finiquito nets severance already paid), V338:Q10 (a Baja's worked days are paid; no #49), V338:Q11 (guards covered, paid up to the date), V338:Q2 (gates).

**Decided by the user (2026-12-19):** V338:Q10 (#49 is not opened: a Baja's days worked in the fortnight are paid by its run up to the termination date, ours standing for pay; the Baja stays a V338 movement; the finiquito covers benefits only); V338:Q11 (D-1 b: the movements, declarations and gate cover guards, and a guard keeps being paid his validated attendance up to the termination or suspension date).

**Reconciled 2026-12-19:** the merge queue, the registration migration (`reg_v338_codes`, written whole in `docs/decisions/lists/v338/RECONCILE.md`), the ADR-0017 numbers, the migration stamps and the TC blocks are in RECONCILE.md, which wins over this list where they differ.

**Provisional points:** BR-PRL-073 (conflict #48, `SALARIO_FIJO` only), conflict #50 (BR-NUM-002: `MOV`, `FI`, `EM-`), BR-PRL-082 (the finiquito: conflicts #40 and #41 noted), the labour reviewer for all three (`pending.md`); every "Taken provisionally" line below.

**Prototype references.** ASTRA338 lines are payload lines of `core-astra.html`; V270 lines of `docs/prototype4/ASTRA_V270.html`. Names in V338's sample staff are never copied: EM-D codes only.

---

## PRL-0: The file columns both payroll tracks read; the V338 registration migration

Small, first, merged before T-PRL-RUN and HR-1 write a migration. Advisor and db-reviewer before the merge (it touches the approval engine's closed lists).

### Entities
Owner `payroll`, migration `prl_v338_file_columns`. **`payroll_employee`** gains (every existing file keeps its behaviour):
- `overtime_allowed` boolean NOT NULL, `productivity_allowed` boolean NOT NULL: V338's "Conceptos sujetos a autorización" (ASTRA338 L37226-37230, L35493 `checkEntitlements`). Backfill `true` for every existing file; the column default after the backfill is `false` (V338's unchecked box).
- `isr_method` text NOT NULL DEFAULT `AUTOMATICO`, check `IN ('AUTOMATICO', 'OPERADOR')` (V338's "Automático"/"Operador", L37393, L37231-37232).
- `given_names`, `surnames`: trimmed one-line texts of 1 to 120 characters, both or neither (`payroll_employee_names_ck`; L37396, L38646-38647). Null on existing files.
- `licence_status` text, check `IN ('SI', 'NO')`, nullable; `licence_status IS DISTINCT FROM 'NO' OR licence_number IS NULL` (L38307-38308, L38607-38608). Existing `licence_number` rows keep a null status.

`payroll_settings.employer_igss_number` already exists (T-PRL P4); nothing changes in PRL-0.

Owner `ledger` (with the approval and treasury checks beside it, as `V20261214000000__reg_v270_codes.sql`), migration **`V20261219000000__reg_v338_codes`** (registration only, written by the orchestrator). **Its full contents are in `docs/decisions/lists/v338/RECONCILE.md`, "The registration migration"**: it restates whole, from their newest text, `system_account_role_ck` (+ `JUDICIAL_WITHHOLDINGS_PAYABLE`, RUN-4), `journal_entry_origin_check` (+ `ASSOCIATION`), `journal_entry_origin_type_ck` (+ `ASSOCIATION` with `DI`, `EG`), `journal_entry_document_ck` (+ `PAYROLL` `PL` on `PAYROLL_PAYMENT` and `PAYROLL_LOT`, RUN-1; + the four `ASSOCIATION_*` documents, T-ASOC), the three approval objects (+ `PAYROLL_HELD_CASE` {1}, `PAYROLL_FILE_CHANGE` {1}, `ASOC_CREDIT` {1}, `ASOC_RELEASE` {2}, `ASOC_LOT_CANCEL` {1}; `approval_round_step_count_ck` and `approval_subject_steps()` from `V20261214510000__apr_payroll_two_steps.sql`, so `PAYROLL` stays {1, 2} and 2), `approval_round_withdrawn_ck` (+ `PAYROLL`, for RUN-2's recall: ADR-0017 amendment 23) and `bank_reference_document_kind_ck` (+ `ASSOCIATION_DISBURSEMENT` with `CHEQUE`, `ACH`, `ELECTRONICO`). Its header carries the RULE of the V270 file: no V338 track restates these objects; each track adds its own guard, plan, `SubjectType` value and "Por atender" line.

**The HR seams (PRL-0, reconciled 2026-12-19).** So T-PRL-RUN codes against HR's interfaces before HR merges, PRL-0 declares in `payroll.prl.hr` the internal interfaces whose signatures HR-1, HR-2 and HR-4 fix below, each with a no-op implementation: `PersonnelMovements` (`authoriseWithRun`, `withdrawForCase`, `authoriseForCase` do nothing; `registered` answers none), `PersonnelControl` (`requireConfirmed` passes; `makers` answers none; `roster` is not called until HR-2), `PersonnelAnnexes` (`freeze`, `requireUnchanged` do nothing). HR-1, HR-2 and HR-4 replace the no-ops; no other code changes then.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-003 (rev.) | Open a file: also takes `overtimeAllowed`, `productivityAllowed`, `isrMethod`, `givenNames`, `surnames`, `licenceStatus` | existing | `payroll.employee` | BR-PRL-019, BR-PRL-070 |
| UC-PRL-005, UC-PRL-004 (rev.) | The file and the list show them (the list's name column prefers `surnames, givenNames`) | existing | `payroll.read` | BR-PRL-019, BR-PRL-070 |
| UC-PRL-006 (rev., until HR-3 retires it) | The patch takes them, so T-PRL-RUN's tests can set them | existing | `payroll.employee` | BR-PRL-070 |

### Rules
- **BR-PRL-070 (new; V338:Q6, P2-9).** The file holds two contract permissions, overtime and the productivity bonus (both "No" for a new hire unless chosen), the ISR method (`AUTOMATICO`: projected by the system, BR-PRL-028; `OPERADOR`: typed monthly with a reference, a-72), the given names and surnames, and the driving-licence status. A pay entry of overtime or productivity for a file without its permission is refused (enforced by T-PRL-RUN's RUN-3, V3-C4); the `OPERADOR` method is RUN-4's (V3-C5). They change only through an authorised `CONTRATO` or `IDENTIDAD` file change (HR-3) once HR-3 lands.
- **BR-PRL-019 (rev.).** The new fields in the Statement.

### Design
**ADR-0017 amendments (numbered by RECONCILE.md, in the merge order of the slices that bring their guards).** Amendment 23 is T-PRL-RUN's (`PAYROLL_HELD_CASE` {1}, and `PAYROLL` withdrawable); 25, 26 and 27 are T-ASOC's (`ASOC_CREDIT` {1}, `ASOC_RELEASE` {2}, `ASOC_LOT_CANCEL` {1}), drafted in their lists. This track's:

> **Amendment 24 (2026-12-19). `PAYROLL_FILE_CHANGE` allows {1}.** A change to an employee's labour file in one of five scopes (identity, contract, payment, organisation, salary-book data; register V338:Q6, reversing N-37) is submitted by its proposer, a holder of `payroll.employee` (the `SUBMIT` step), and authorised or rejected straight after by another holder of `payroll_change.approve` (BR-APR-002, ADMIN included). One step: a change has no amount tiers.
> - **Several rounds per request, none withdrawn.** A request returned for correction or closed "No autorizada" ends its round `REJECTED`; a corrected request is sent again on a new round (as `BUDGET_SEGMENT`, amendment 19). A draft has no round. `PAYROLL_FILE_CHANGE` is not in `approval_round_withdrawn_ck`.
> - **Where it is kept.** The registration migration `reg_v338_codes` adds the type to the three approval objects. Slice HR-3's migration adds `payroll_file_change_guard` (`PENDIENTE` ↔ an `OPEN` round of the request; `AUTORIZADA` ↔ that round `APPROVED`; `DEVUELTA` and `NO_AUTORIZADA` ↔ its latest round `REJECTED`); `approval.api.SubjectType.PAYROLL_FILE_CHANGE` mirrors it.
> - **Consequences.** UC-APR-001 shows the plan (`PayrollFileChangeApprovalPlans`); "Por atender" (UC-REP-004) counts these rounds in the existing line `PAYROLL_CHANGE_APPROVAL`. Slice HR-3 adds the guard, the plan and the count.
>
> **Personnel movements: no subject.** An Alta, a Baja or an IGSS suspension is authorised by the run's own `PAYROLL` round (V338:Q6; ASTRA338 L36439-36459): its `APPROVE` step authorises every registered movement of the run's fortnight. A round per movement would rebuild the one-by-one route V338 removed (lane P2, "Removed"). The movements' recorders and the declarants are barred from that round through `Approvals.recordEdit` on submission (T-PRL-RUN's makers bar, P2-11, read through `PersonnelControl.makers`; `Approvals.kt:231`).
>
> **Salary advance: no subject** (T-TRE's list, TRE-1 "Design"): the extraordinary salary advance is an employee payment approved on the existing `PAYMENT` {1} round.

### Stages
1. The registration migration (orchestrator; db-reviewer, advisor) and `prl_v338_file_columns` (db-reviewer).
2. The file's service, the three use-case revisions, `PayrollExportPart` unchanged (no new table). Web: the file page shows the fields; the open and edit dialogs take them.

**Specs:** `payroll.files.spec.ts`. **Seeds:** `170_demo_payroll.sql` (the backfill covers its 16 files; no count moves).

### Touches the serial core and other tracks
- **Approval engine, journal and treasury closed lists:** the registration migration; no guard, plan or enum value. It is the first serial merge (RECONCILE.md); db-reviewer and advisor.
- **T-PRL-RUN:** reads `overtime_allowed`, `productivity_allowed`, `isr_method` (RUN-3, RUN-4) and codes against the HR seams. **T-ASOC:** its subjects, origin, documents and bank-reference kind in the registration. **T-TRE:** none (its advance uses `PAYMENT`).

### Conflicts
None.

### Reversed answers
None (PRL-0 adds columns; the reversals are HR-3's).

### Taken provisionally
- Existing files get both permissions `true`, so no pay already flowing stops.
- ISR method default `AUTOMATICO`.
- The HR seams are declared by PRL-0 with no-op implementations (RECONCILE.md, contract 1).

### What the user decides
None.

### V338 parity notes
- V338's DPI admits spaces and dashes up to 160 characters (L38606): ours stays the partner's 13-digit CUI (BR-SUP-023). The IGSS affiliation stays digits, 1 to 20 (`V20261211170200__prl_labour_file.sql:55`), not V338's 32 characters.

---

## HR-1: Alta, Baja and IGSS suspension as movements authorised with the run

### Entities
Owner `payroll`, migration `prl_personnel_movements`.

**`payroll_personnel_movement`** (new):
- `number` `MOV-YYYY-NNNNNN` (`numbering`, BR-NUM-002; V338 `MOV-0001`, L37406);
- `kind`: `ALTA`, `BAJA` or `SUSPENSION`;
- `status`: `BORRADOR` (a draft), `REGISTRADA`, `AUTORIZADA`, `RETIRADA` or `DESCARTADA` (a discarded draft);
- `period_id`, `frequency`: the fortnight's control it belongs to (HR-2's windows);
- `payroll_employee_id`: null only on an Alta draft;
- `effective_from`; `effective_to` (a suspension's last day, may span months, L38577);
- `reference` (3 to 100: Baja and suspension), `reason` (Baja, optional, up to 200);
- `salary_adjustment` (suspension, cents, 0 to the salary in force; "Ajuste salarial respaldado", L37360, L38582);
- `proof_key`, `proof_name`, `proof_mime`, `proof_size` (suspension; ADR-0019);
- `draft_data` jsonb (a draft's typed values, unvalidated; null once registered);
- `revision`, `run_id` (the authorising run), `authorised_by/at`, `withdrawn_by/at`, `withdraw_reason`, `recorded_by`; standard columns.
- **Checks:** each kind's columns; `REGISTRADA`, `AUTORIZADA` and `RETIRADA` hold an employee; `AUTORIZADA` holds `run_id` and `authorised_by/at`; `RETIRADA` holds its reason.
- **Uniqueness:** one live (`BORRADOR` with an employee, or `REGISTRADA`) movement per employee (L37405).
- **Guard** `payroll_personnel_movement_guard`: status moves only `BORRADOR` → `REGISTRADA` | `DESCARTADA`, `REGISTRADA` → `AUTORIZADA` | `RETIRADA`; `AUTORIZADA` needs a run of the same period and frequency whose `PAYROLL` round is `APPROVED`; nothing changes an `AUTORIZADA`, `RETIRADA` or `DESCARTADA` row.

**`payroll_request_revision`** (new, append-only; one table for every correctable request of HR-1 and HR-3): `subject_kind` (`MOVEMENT`, `FILE_CHANGE`, `PAY_CHANGE`, `STAFF_DOCUMENT`), `subject_id`, `revision`, `snapshot` jsonb, `note` (the return note it answers), `recorded_by`, `recorded_at`; unique `(tenant, subject_kind, subject_id, revision)`.

**`payroll_employee`** (rev.):
- `status` gains `ALTA_REGISTRADA` (an Alta not yet authorised) and `ALTA_RETIRADA` (a withdrawn Alta); the guard allows `ALTA_REGISTRADA` → `ACTIVO` only with an `AUTORIZADA` hire movement and → `ALTA_RETIRADA` only with a `RETIRADA` one; `ACTIVO` → `BAJA` only with an `AUTORIZADA` Baja (UC-PRL-009 is retired).
- `payroll_employee_employee_uq` becomes a partial unique index excluding `ALTA_RETIRADA` (a re-hire after a withdrawn Alta); a `BAJA` file still blocks a re-hire (BR-PRL-019; L38610-38612).
- **Re-hiring a terminated person (checked 2026-12-19): not possible in this build, as in V338.** Both unique indexes (one file per partner, so one CUI; and the IGSS affiliation) exclude only `ALTA_RETIRADA`, so a `BAJA` file keeps its CUI and IGSS number and a new Alta for the same person answers `PRL_HIRE_IDENTITY_TAKEN`. V338 refuses the same (its DPI and IGSS check reads every file, terminated included, ASTRA338 L38610-38612, called by the Alta at L37409-37414). One file per partner also keeps T-TRE's `SalaryAdvanceWindow.check(employeeId, date)` unambiguous. A re-hire (reopening the `BAJA` file by a new Alta movement, or a second file per partner) is a backlog item, listed under "V338 parity notes".
- New partial unique index on `(tenant_id, igss_number)` where not null and the status is not `ALTA_RETIRADA` (L38610-38612, L37412-37414); the build checks the seeds hold no duplicate first.

**Files (ADR-0019):** part `payroll-suspension-proof`, PDF, JPEG or PNG, at most 1 048 576 bytes, type read from the stored bytes (L37365-37373); owner `payroll`; kept with its movement, a withdrawn one included.

**Lock orders** (added to `backend/CLAUDE.md`):
- Recording or correcting a movement: the period `FOR SHARE` (it waits for a run's status change, which holds it `FOR NO KEY UPDATE`), then for an Alta the transaction-level advisory lock `payroll.employee-code:<tenant>`, the partner (`partners.api.Employees`), the file insert, the salary and concept inserts; for a Baja or a suspension the file `FOR UPDATE`; then the movement.
- Authorising with the run (inside UC-PRL-022): after the period and the run, the movements in id order, their files in id order, the settings row.

**Audit:** `payroll_movement.create`, `.update`, `.withdraw`, `.discard`, `.authorise`; the file's `payroll_employee.create` on an Alta.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-100 (new) | Record an Alta (or save its draft) | `POST /api/v1/payroll/movements/hires` (`Idempotency-Key`) | `payroll.employee`, and `employee.create` (or `employee.update` when the CUI is a known employee) | BR-PRL-071, BR-PRL-072, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-SUP-023, BR-NUM-002 |
| UC-PRL-101 (new) | Record a Baja (or save its draft) | `POST /api/v1/payroll/movements/terminations` (`Idempotency-Key`) | `payroll.employee` | BR-PRL-071, BR-PRL-074 |
| UC-PRL-102 (new) | Ask to upload a suspension's proof | `POST /api/v1/payroll/movements/suspension-proofs/uploads` | `payroll.employee` | BR-PRL-073 |
| UC-PRL-103 (new) | Record an IGSS suspension with its proof (or save its draft) | `POST /api/v1/payroll/movements/suspensions` (`Idempotency-Key`) | `payroll.employee` | BR-PRL-071, BR-PRL-073 |
| UC-PRL-104 (new) | Change a movement: complete a draft, or correct a registered one (a new revision) | `PUT /api/v1/payroll/movements/{id}` (`If-Match`) | `payroll.employee` | BR-PRL-071..074, BR-PRL-078 |
| UC-PRL-105 (new) | Withdraw a registered movement with a reason ("Retirada"), or discard a draft | `POST /api/v1/payroll/movements/{id}/withdraw` (`If-Match`) | `payroll.employee` | BR-PRL-071 |
| UC-PRL-106 (new) | List movements (period, frequency, kind, status, employee) | `GET /api/v1/payroll/movements` | `payroll.read` | BR-PRL-071 |
| UC-PRL-107 (new) | See a movement with its revisions | `GET /api/v1/payroll/movements/{id}` | `payroll.read` | BR-PRL-071, BR-PRL-078 |
| UC-PRL-108 (new) | Download a suspension's proof | `GET /api/v1/payroll/movements/{id}/proof` | `payroll.read` | BR-PRL-073 |
| UC-PRL-022 (rev.) | Approving a run authorises its fortnight's registered movements (the call wired by HR-1; held people's movements wait for their case, T-PRL-RUN) | existing | existing | BR-PRL-071, BR-PRL-030 |
| UC-PRL-009 (**retired**) | Replaced by UC-PRL-101; its endpoint is removed, its id never reused | — | — | BR-PRL-019 |
| UC-PRL-056 (rev.) | `SUSPENSION` is no longer recorded here (`NOT_ALLOWED_VALUE`; an existing one stays readable and decidable) | existing | existing | BR-PRL-047, BR-PRL-073 |
| UC-PRL-003 (rev.) | Stays for loading an existing employee's file (the initial load); a file it opens whose hire date falls in a fortnight's window appears in that control and annex as "En expediente" | existing | existing | BR-PRL-019, BR-PRL-075 |
| UC-PRL-005, 004, 008, 011 (rev.) | The file shows its movements and the new statuses; a post and attendance are accepted for an `ALTA_REGISTRADA` guard | existing | existing | BR-PRL-019, BR-PRL-022 |
| UC-PRL-041 (rev.) | The employer's IGSS number is set once (by the first authorised Alta or here while empty); a change afterwards is an `IDENTIDAD` file change (HR-3) | existing | existing | BR-PRL-072 |
| UC-PAY-071, UC-PAY-073 (rev., T-TRE's) | The salary-advance window answers `PENDING_MOVEMENT` for an employee with a `REGISTRADA` movement (ASTRA338 L36409) | existing (T-TRE) | existing | BR-PAY-053, BR-PRL-071 |

### Rules
- **BR-PRL-071 (new; V338:Q6, P2-1; reverses lane P2's one-by-one recommendation).** A holder of `payroll.employee` records an Alta, a Baja or an IGSS suspension in the open fortnight of the employee's frequency (HR-2's windows; a period of that frequency whose live ordinary or advance run is absent or `BORRADOR`, L37377-37381); otherwise `PRL_MOVEMENT_PERIOD_CLOSED`. One live movement per employee (`PRL_MOVEMENT_PENDING`, L37405). A registered movement takes effect in the fortnight's run at once (the roster projects it, L36424-36437) and is authorised when Gerencia approves that run (UC-PRL-022): each `REGISTRADA` movement of the run's control turns `AUTORIZADA`, stamped with the run (L36450-36457); an Alta's file turns `ACTIVO`, a Baja's `BAJA`. A held person's movement waits for the case (T-PRL-RUN), which authorises it or withdraws it. Until the run leaves `BORRADOR` the recorder may correct it (a new revision, BR-PRL-078) or withdraw it with a reason of 3 or more characters (`RETIRADA`, L39751-39762); a withdrawn Alta's file turns `ALTA_RETIRADA`. An authorisation is not undone by the run's later return or void: a mistaken hire is ended by a Baja. A draft (`BORRADOR`) holds typed values only, takes no effect and is completed or discarded (L37257-37267).
- **BR-PRL-072 (new; P2-9).** An Alta carries: the person (given names, surnames, CUI, birth date, address, phone, IGSS affiliation, driving licence), the contract (position, scheme, frequency, hire date inside the open fortnight, work centre, activity, rest day for `SALARIO_FIJO`), the organisation (branch, business line, cost centre, project, department, section), the pay (monthly salary > 0 and not below the minimum, BR-PRL-020; an optional monthly extra bonus written as a `BONO_EXTRA` concept from the hire date; the two permissions and the ISR method, BR-PRL-070) and the payment (method; bank, account type and number for a transfer, L37153-37160). Recording it registers the person as an employee partner through `partners.api.Employees` (a known `ACTIVO` CUI with no file, or only a withdrawn Alta's, is reused, its name and bank details updated by the partner's own rules; BR-SUP-023), opens the file `ALTA_REGISTRADA` with the code `EM-NNNNNN` (one more than the company's highest `EM-` six-digit code among files, L35677-35681) and writes the `INGRESO` salary row. The CUI and the IGSS affiliation are unique among the company's files, terminated ones and pending hires included, a withdrawn Alta's excepted (`PRL_HIRE_IDENTITY_TAKEN`, `params.field`; V338 also checks every file, terminated included, ASTRA338 L38610-38612, L37409-37414). While the settings hold no employer IGSS number, every pending Alta carries the same proposed one (`PRL_EMPLOYER_IGSS_MISMATCH`), and the first authorised Alta writes it to the settings (L37238-37243, L37423-37426). On authorisation, the hire's bank details are verified by the approver when the approver holds `employee.verify` and is neither their setter nor the employee's linked user (BR-SUP-023's bars); otherwise they stay unverified and the payment's check applies (UC-PRL-026).
- **BR-PRL-073 (new, provisional: V338:Q7, conflict #48; P2-8; V338:Q11 for guards).** An IGSS suspension carries its dates (it may start before the fortnight and span months, its last day on or after the fortnight's start), its document reference and a proof: a PDF, JPEG or PNG of at most 1 MB, its type read from the stored bytes (`FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED`). A `SALARIO_FIJO` person whose suspension is in force on the fortnight's cut-off date is out of that fortnight (BR-PRL-075); a guard (`TURNOS`) stays in it and is paid his validated attendance up to the suspension's start (V338:Q11). A typed, backed salary adjustment (0 to the salary in force) is deducted prorated by the suspension's days that fall inside the period over its total days, rounded half up to the cent (L34866-34871); the same holds for an approved `AUSENCIA_SIN_GOCE` document that carries one (L38582, UC-PRL-056). The salary ÷ 30 × days of BR-PRL-005 no longer applies to these two (conflict #48).
- **BR-PRL-074 (new; V338:Q10, V338:Q11).** A Baja carries its date inside the open fortnight, on or after the hire, and a document reference (3 to 100 characters); a reason is optional (the file's `termination_reason` takes the reason, else "Documento <reference>"). A Baja does **not** take the person out of that fortnight's run: the run pays the days worked up to the termination date, as built (UC-PRL-017 A2, BR-PRL-019: a `SALARIO_FIJO` file prorated to the date, a guard his validated attendance up to it); no run of a later period takes the person. The finiquito (HR-5) covers the benefits only. V338 drops such a person (ASTRA338 L35603); the user kept ours for pay (V338:Q10), so no conflict row is opened.
- **BR-PRL-019 (rev.).** The new statuses; a file enters by an authorised Alta or the initial load (UC-PRL-003), ends by an authorised Baja; re-hire after a withdrawn Alta.
- **BR-PRL-047 (rev.).** `SUSPENSION` leaves the document route (L38583-38586: it is "Registrada" with the run); `CONTRATO` and both permits keep it; an `AUSENCIA_SIN_GOCE` may carry the backed adjustment (provisional, #48).
- **BR-PRL-043 (rev.).** A concept row is also written by an authorised Alta's extra bonus.
- **BR-PRL-020 (rev.).** The first salary row is also written by an Alta.
- **BR-SUP-023 (rev.).** The details may be set by an Alta (the recorder) and verified by the run's approval (the approver), the bars unchanged.

### Design
**Why the file exists before the authorisation.** The run's lines need a file (`payroll_run_line.payroll_employee_id`); V338 projects the hire into a view of the roster (L36424-36437) and installs it at approval (L36439-36459). Here the file is created `ALTA_REGISTRADA` with the movement, every use case on files keeps refusing anything but `ACTIVO` (`LabourFileService.kt:558`, `PRL_EMPLOYEE_NOT_ACTIVE`), so no pay change, document or application reaches an unauthorised file, and its corrections go through UC-PRL-104. A guard's post (UC-PRL-008) and attendance (UC-PRL-011) are the exception: operations, not pay.

**The run's file selection** (`PayrollRunComputation.kt:601-622` reads files by dates, not status) is replaced in HR-2 by the roster (BR-PRL-075); until HR-2 merges, HR-1 adds `status <> 'ALTA_RETIRADA'` to it.

**Internal interface `prl.hr.PersonnelMovements`** (same module, used by T-PRL-RUN; signatures fixed here so both tracks code in parallel):
- `authoriseWithRun(runId, periodId, frequency, approver, heldEmployeeIds)`;
- `withdrawForCase(movementId, reason, actor)` and `authoriseForCase(movementId, runId, actor)` (the held case's outcome);
- `registered(periodId, frequency)`: the movements a run's annex and makers bar read.

**`payroll.api.SalaryAdvanceWindow` (T-TRE's, declared and implemented by `payroll` in `payroll.prl`, read by `purchasing`; `T-TRE.md`, TRE-1 "Design"):** HR-1 adds the reason `PENDING_MOVEMENT` to `check(employeeId, date)` and leaves such employees out of `eligible(date)`: the employee has a `REGISTRADA` movement (a draft takes no effect and does not count; an `ALTA_REGISTRADA` file already answers `FILE_NOT_ACTIVE`). Read-only, no lock, as the window is.

**`partners.api.Employees` (rev., owner `partners`, built by HR-1; `payroll` calls down an existing edge):** `register(command)` (a new `ACTIVO` employee, its `EMP-` number, bank details set by the actor), `updateIdentity(id, name, cui, actor)`, `setBank(id, details, actor)`, `verifyBank(id, actor)`; each enforces BR-SUP-023 as UC-SUP-012..014 do and writes the partner's audit event. `payroll → partners` already exists.

**Screens** (`add-screen`): "Altas", "Bajas" and "Suspensiones del IGSS" pages of the fortnight (route `/nomina/personal/:kind`, `:kind` one of `altas`, `bajas`, `suspensiones`, any other value not found; HR-2's literal `/nomina/personal/control` is declared before it), each with its form, its drafts and its registered rows (correct, withdraw); the Alta form in V338's four groups (L37353-37357). **Menu:** this track declares the `MenuEntry` ids `payroll-hires`, `payroll-terminations` and `payroll-suspensions` (`group: 'payroll'`) in the payroll area's menu file; T-UI's "Proceso" panel lists them (ADR-0028 amendment 1); this track never edits `rail.ts`.

**Errors (new):** `PRL_MOVEMENT_PERIOD_CLOSED` (409, `params.reason`: `NO_PERIOD`, `RUN_PAST_DRAFT`), `PRL_MOVEMENT_DATE_INVALID` (422, `params.min`, `params.max`), `PRL_MOVEMENT_PENDING` (409, `params.movement`), `PRL_MOVEMENT_STATUS_INVALID` (409, `params.status`), `PRL_HIRE_IDENTITY_TAKEN` (409, `params.field`: `cui`, `igssNumber`), `PRL_EMPLOYER_IGSS_MISMATCH` (422, `params.expected`).

### Stages
1. Migration (db-reviewer), `partners.api.Employees` additions, UC-PRL-100..101, 104..107, the run selection's filter.
2. Suspensions and files: UC-PRL-102, 103, 108; UC-PRL-056's revision.
3. The authorisation in UC-PRL-022; UC-PRL-009 retired (tests that end a file move to a Baja authorised by a run, or to a test-support fixture).
4. `PENDING_MOVEMENT` in T-TRE's `SalaryAdvanceWindow` (waits for T-TRE's stage 1 merge; a test of the window's new reason, TC-PAY-073-02; TC-PAY-073-01 is T-TRE's).
5. Web.

**Specs:** new `payroll.movements.spec.ts`; `payroll.files.spec.ts` (no "Dar de baja" button); `payroll.runs.spec.ts` (an approval authorises). **Seeds:** none move. **Demo:** `scripts/demo-data.py` gains one Alta for an `EM-D` sample.

### Touches the serial core and other tracks
- **`partners`:** four `api` methods (additive). **Approval engine:** none (rides `PAYROLL`). **Posting:** none.
- **T-PRL-RUN:** UC-PRL-022's approve calls `authoriseWithRun`; held cases call the two case methods. The advisor reviews the merge (approvals, migrations).
- **T-TRE:** HR-1 extends T-TRE's `payroll.api.SalaryAdvanceWindow` with `PENDING_MOVEMENT` and rebases onto its stage 1.

### Conflicts
- **New #48: BR-PRL-005 (Confirmed) against BR-PRL-073.** V338 drops a person whose IGSS suspension is in force on the cut-off date from the fortnight and replaces salary ÷ 30 × days by a typed backed adjustment, prorated, for suspensions and unpaid absences (ASTRA338 L35604-35605, L34866-34871, L38582). Decided by V338:Q7: built provisional, BR-PRL-005's text unchanged, the labour reviewer's question in `pending.md`.
- **New #50 (reconciled 2026-12-19): BR-NUM-002 (Confirmed) against BR-PRL-071, BR-PRL-072 and BR-PRL-077.** The movement's `MOV-YYYY-NNNNNN` and the file change's `FI-YYYY-NNNNNN` are types BR-NUM-002 does not list, and the file code `EM-NNNNNN` is a code with no year (BR-NUM-002: every code `TIPO-YYYY-NNNNNN`). Decided by V338:Q6 (V338 wins outside the invariants; V338 L37406, L38665, L35677-35681), provisional; BR-NUM-002's statement is widened through `add-business-rule` as conflicts #28, #29, #31 did; `EM-` is no counter: one more than the company's highest `EM-` code among files (BR-PRL-072), its unique index refusing a race, as BR-INV-018's codes.
- **#49 is not opened** (V338:Q10): a Baja's days worked are paid by the fortnight's run, as built.

### Reversed answers
- **R-37** (`register.md:534`, "days ÷ 30, the rule stands"): the typed backed adjustment returns for suspensions and unpaid absences (provisional, #48).
- **N-38, N-40 as built** (`register.md:546`; the approved T-PRL P3 list, `register.md:573`): an IGSS suspension is no longer a staff document approved one by one (V270 L34451-34470); it is a movement authorised with the run.

### Taken provisionally
- UC-PRL-003 stays for the initial load (no V338 path loads existing staff); its files show as "En expediente" (V338 does the same for files without a request, L35631-35634).
- An Alta registers the employee partner at once (one form, as V338); a withdrawn Alta leaves the partner, never deleted.
- The `EM-NNNNNN` code is payroll's own (numbering's counters are yearly, `NumberSequences.kt:12`); the movement's number is `MOV-YYYY-NNNNNN`.
- An authorisation survives the run's return or void.
- The approver verifies the hire's bank details when he may (BR-SUP-023's bars).
- Baja keeps an optional reason (it costs one field; the file's column needs a text).
- A guard's post and attendance are accepted on an `ALTA_REGISTRADA` file.
- No movement is recorded before its period is opened (UC-PRL-047).

### Decided (V338:Q11)
**D-1 (b):** the movements, declarations and gate cover every scheme, guards included; a guard keeps being paid his validated attendance up to the termination or suspension date. BR-PRL-073's drop applies to `SALARIO_FIJO` only, and no Baja drops anyone (V338:Q10). This binds T-PRL-RUN too.

### V338 parity notes
Left out:
- The one-by-one movement decision `decidePersonnel` (L37429-37440) and its "Pendiente"/"Devuelta" states: V338 keeps them for older saved data only (L36413-36421).
- "Gerencia cerró el alta de esta persona para este mes" (L37400): no route here closes a movement unauthorised (the held case withdraws it).
- The pre-filled sample hire, practice books and the staff-login role switch (scaffolding, L36271-36330, L36695-36705).
- A DPI with spaces or dashes (ours: 13 digits).
- Re-hiring a terminated person: refused, as in V338 (Entities); a backlog item for the build's wave-end report.

---

## HR-2: Declarations and the "Control de personal" gate

### Entities
Owner `payroll`, migration `prl_personnel_control`.

**`payroll_hr_control`** (new): `period_id`, `frequency` (unique per company), `confirmed_by`, `confirmed_at`, `roster_fingerprint` (sha-256 hex of the roster at confirmation); standard columns. Created by the first declaration.

**`payroll_hr_declaration`** (new, append-only, the history V338 keeps, L35673): `control_id`, `kind` (`ALTA`, `BAJA`, `SUSPENSION`), `answer` (boolean), `fingerprint` (of the kind's movement list), `movement_ids` (uuid[]), `declared_by`, `declared_at`. The latest per kind is the answer.

**The control's window** (V338's two cuts, L35553-35555): a `Q1` period is days 1-15; `Q2` days 16 to the end; a `MES` period of `MENSUAL_ANTICIPO` days 16 to the end (days 1-15 belong to its `Q1` advance control); a `MES` period of `MENSUAL` the whole month.

**Lock order:** the period `FOR SHARE`, the control `FOR UPDATE`.

**Audit:** `payroll_hr_declaration.create`, `payroll_hr_control.confirm`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-109 (new) | See a fortnight's control: the three declarations with author and time, each kind's movements, the included staff and the excluded with their reason, its drafts and pending decisions, whether it is ready, and both fingerprints | `GET /api/v1/payroll/periods/{id}/personnel-control?frequency=` | `payroll.read` or `payroll.employee` | BR-PRL-075, BR-PRL-076 |
| UC-PRL-110 (new) | Declare "Sí" or "No" for a kind, on the fingerprint seen | `PUT /api/v1/payroll/periods/{id}/personnel-control/declarations/{kind}` | `payroll.employee` | BR-PRL-076 |
| UC-PRL-111 (new) | "Confirmar personal e iniciar grabación" on the roster fingerprint seen | `POST /api/v1/payroll/periods/{id}/personnel-control/confirm` | `payroll.employee` | BR-PRL-076, BR-PRL-075 |
| UC-PRL-017, 020, 021, 048, 022 (rev.) | An `ORDINARIA` or `ANTICIPO` run is prepared, recomputed, submitted, reviewed and approved only on a confirmed, current control (`PRL_PERSONNEL_NOT_CONFIRMED`); its staff are the roster's | existing | existing | BR-PRL-076, BR-PRL-075, BR-PRL-030 |

### Rules
- **BR-PRL-075 (new; P2-2; L35600-35609).** The roster of a control is every file of its frequency that is `ACTIVO`, or `ALTA_REGISTRADA` by a movement of the control, hired on or before the cut-off date (the period's end) and not ended before the window, less the excluded, each with its reason: `ALTA_POSTERIOR` (hired after the cut-off), `SUSPENSION_VIGENTE` (a `SALARIO_FIJO` file with a suspension, registered or authorised, in force on the cut-off date: BR-PRL-073, provisional; a guard is never excluded, V338:Q11). A file with a Baja in the fortnight is included with its projected termination and paid up to it (BR-PRL-074, V338:Q10); V338's `BAJA_EN_QUINCENA` exclusion is not built. The roster's fingerprint covers each file (id, hire, termination, salary in force, reason), the staff documents and suspensions overlapping the period, and the live movements (L35613-35618).
- **BR-PRL-076 (new; P2-2; L35619-35697).** For each kind a holder of `payroll.employee` declares whether the fortnight has movements: "Sí" needs at least one registered or authorised movement of the kind (or a file "En expediente"), "No" needs none and no draft of the kind (`PRL_DECLARATION_INVALID`, `params.reason`: `NONE_TO_DECLARE`, `MOVEMENTS_EXIST`, `DRAFTS_EXIST`). An answer holds while its fingerprint matches the kind's current list; a change makes it stale and it is declared again, the old answer kept. With the three answers current, no movement draft of the control and no `PENDIENTE` file change of its staff, the same person confirms the roster ("Confirmar personal e iniciar grabación"). The run's steps check the control is confirmed and its roster fingerprint unchanged (`PRL_PERSONNEL_NOT_CONFIRMED`, `params.reason`: `DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED`, `ROSTER_CHANGED`, with `params.kinds`). `COMPLEMENTARIA`, `AGUINALDO` and `BONO14` runs are outside the gate.
- **BR-PRL-030 (rev.).** The gate in the Statement.

### Design
**Internal interface `prl.hr.PersonnelControl`** (used by the run's services; T-PRL-RUN rebases onto HR-2): `roster(periodId, frequency)` (included files with any projected termination and the absence adjustment of BR-PRL-073 in cents, the excluded with reasons), `requireConfirmed(periodId, frequency)`, `makers(periodId, frequency)` (movement recorders and declarants, for T-PRL-RUN's bar). HR-2 replaces the run's file selection (`PayrollRunComputation.kt:601-622`) with `roster(...)` and adds the five checks; **a file with a registered Baja is still `ACTIVO` with no termination date while its lines are computed (the Baja is authorised with the run's approval), so HR-2's UC-PRL-017 and 020 revision prorates it from the roster's projected termination** (BR-PRL-019's arithmetic as built, fed the projected date; V338:Q10), and the authorisation writes that date to the file; the run's computation of the adjustment instead of the `AUSENCIA_DIAS` addition for `SALARIO_FIJO` suspensions and adjusted absences (`StaffDocumentService.kt:372-383`) is HR-2's too, reading its own roster (reconciled 2026-12-19: T-PRL-RUN lists no such change; HR-2 owns BR-PRL-073's arithmetic, with tests in its UC-PRL-017 block). RUN-2's "Sin importe devengado al 15" (L35607) is an advance rule and stays in RUN-2.

**Fingerprints:** the client sends the fingerprint it saw (V338's `seen`, L35664, L35693); a mismatch is `PRL_CONTROL_CHANGED` (409).

**Screen:** "Control de personal" (route `/nomina/personal/control`, declared before HR-1's `:kind`; `MenuEntry` id `payroll-staff-control`, `group: 'payroll'`, the fifth child of T-UI's "Proceso" panel after "Suspensiones del IGSS", `anyOf` `payroll.read`, `payroll.employee`): the three rows with author and time, the included list (code, given names, surnames, cost centre, salary; the advance paid at month end), the excluded with their reason, and the confirm button (L39076-39099).

**Errors (new):** `PRL_DECLARATION_INVALID` (409), `PRL_CONTROL_CHANGED` (409), `PRL_PERSONNEL_NOT_CONFIRMED` (409).

### Stages
1. Migration (db-reviewer), UC-PRL-109..111, the roster.
2. The gate in the run's five steps; every run test and fixture confirms the control first (a test-support helper); `scripts/demo-data.py` declares and confirms before each run.
3. Web.

**Specs:** new `payroll.control.spec.ts`; `payroll.runs.spec.ts`, `payroll.batches.spec.ts`, `payroll.reports.spec.ts` (their setup confirms the control). **Seeds:** none move.

### Touches the serial core and other tracks
- **T-PRL-RUN:** the roster replaces the file selection; the gate in UC-PRL-017/020/021/048/022. RUN rebases onto HR-2 (the plan's waits).

### Conflicts
None new (#48 takes effect here through the roster, for `SALARIO_FIJO` only).

### Reversed answers
None (UC-PRL-017 A2 stands, V338:Q10).

### Taken provisionally
- One control per period and frequency, with the windows above.
- The gate covers every frequency's and every scheme's ordinary and advance runs (V338:Q11).
- A pending file change of the control's staff blocks the confirmation (V338: any pending file change, L35645).
- Withdrawing a movement does not re-declare on the user's behalf (V338 does, L39760): the answer turns stale and is declared again.

### What the user decides
None (V338:Q10 and V338:Q11 decided the Baja and the guards).

### V338 parity notes
- The fourth declaration "Cambio" (salary changes, L35620-35621) is not part of V338's three-step gate (`controls`, L35619) and is left out.
- "Pendiente de sueldo autorizado" (L35606) cannot occur: every file has its first salary.

---

## HR-3: File-change requests in five scopes; return, close and drafts of every payroll request

### Entities
Owner `payroll`, migration `prl_file_changes`.

**`payroll_file_change`** (new):
- `number` `FI-YYYY-NNNNNN` (V338 `FI-0001`, L38665);
- `payroll_employee_id`;
- `scope`: `IDENTIDAD`, `CONTRATO`, `PAGO`, `ORGANIZACION` or `LIBRO`;
- `before`, `after` jsonb: only the changed fields, `before` read at proposal;
- `support` (3 to 160; optional for `LIBRO`, L38616);
- `status`: `BORRADOR`, `PENDIENTE`, `DEVUELTA`, `AUTORIZADA`, `NO_AUTORIZADA` or `DESCARTADA`;
- `round_id`, `revision`, `decision_note` (up to 300), `proposed_by`, `decided_by/at`; standard columns.
- **Uniqueness:** one open (`BORRADOR`, `PENDIENTE`, `DEVUELTA`) request per employee and scope (L38620, L38662-38664); one `PENDIENTE` change of the employer's IGSS number per company (L38654).
- **Guard** `payroll_file_change_guard`: as amendment 24.

**The scopes** (V338 `assignmentKeys`, L38599, mapped onto every field the built file has):
| Scope | Fields | Writes |
|---|---|---|
| `IDENTIDAD` | given names, surnames, CUI, birth date, address, phone, IGSS affiliation, licence status and number; the company's employer IGSS number | the file; the partner's name (`givenNames surnames`, L38702-38704) and CUI through `Employees.updateIdentity`; the settings' number |
| `CONTRATO` | position, overtime and productivity permissions, ISR method, scheme, frequency, hire date, work centre, activity, rest day | the file (the minimum-wage check of BR-PRL-020 on work centre or activity) |
| `PAGO` | payment method; bank, account type, account number | the file's method; the partner's details through `Employees.setBank` (set by the proposer) and `Employees.verifyBank` (by the approver, when he may) |
| `ORGANIZACION` | department, section, branch, business line, cost centre, project | the file |
| `LIBRO` | nationality, gender | the file |

**`payroll_pay_change`** (rev.): `status` gains `BORRADOR`, `DEVUELTA`, `DESCARTADA` (`RECHAZADO` stays and is shown "No autorizada"); `revision`, `previous_amount` (the value in force at proposal), `decision_note`; the unique pending index becomes one open (`BORRADOR`, `PENDIENTE`, `DEVUELTA`) per employee (L35488); the guard ties `DEVUELTA` to its latest round `REJECTED`.

**`payroll_staff_document`** (rev.): `status` gains `DEVUELTA`; `revision`; `salary_adjustment` (cents, `AUSENCIA_SIN_GOCE` only; HR-1's BR-PRL-073); an insert of kind `SUSPENSION` is refused (the guard).

Revisions of all three go to `payroll_request_revision` (HR-1).

**Lock order (approval of a file change):** the request `FOR UPDATE`, its round (the engine), the file `FOR UPDATE`, the partner (`Employees.lock`), the settings row.

**Audit:** `payroll_file_change.*`; `payroll_pay_change.return`, `.update`, `.discard`; `payroll_staff_document.update`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-112 (new) | Propose a file change in one scope, with its reason (or save its draft) | `POST /api/v1/payroll/employees/{id}/file-changes` (`Idempotency-Key`) | `payroll.employee` | BR-PRL-077, BR-PRL-078, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-SUP-023, BR-APR-001 |
| UC-PRL-113 (new) | Change a file-change request: complete a draft or correct a returned one, and send it (a new revision and round) | `PUT /api/v1/payroll/file-changes/{id}` (`If-Match`) | `payroll.employee` | BR-PRL-077, BR-PRL-078 |
| UC-PRL-114 (new) | Discard a draft file change | `POST /api/v1/payroll/file-changes/{id}/discard` (`If-Match`) | `payroll.employee` | BR-PRL-078 |
| UC-PRL-115 (new) | List file changes | `GET /api/v1/payroll/file-changes` | `payroll.read` | BR-PRL-077 |
| UC-PRL-116 (new) | See a file change with its revisions | `GET /api/v1/payroll/file-changes/{id}` | `payroll.read` | BR-PRL-077, BR-PRL-078 |
| UC-PRL-117 (new) | Authorise a file change (values in force checked unchanged) | `POST /api/v1/payroll/file-changes/{id}/approve` (`If-Match`) | `payroll_change.approve` | BR-PRL-077, BR-APR-001, BR-APR-002, BR-SUP-023 |
| UC-PRL-118 (new) | Return a file change for correction, with a note | `POST /api/v1/payroll/file-changes/{id}/return` (`If-Match`) | `payroll_change.approve` | BR-PRL-078, BR-PRL-079 |
| UC-PRL-119 (new) | Close a file change unauthorised ("No autorizada"), with a note | `POST /api/v1/payroll/file-changes/{id}/close` (`If-Match`) | `payroll_change.approve` | BR-PRL-078, BR-PRL-079 |
| UC-PRL-120 (new) | Return a pay change for correction, with a note | `POST /api/v1/payroll/pay-changes/{id}/return` (`If-Match`) | `payroll_change.approve` | BR-PRL-042, BR-PRL-078, BR-PRL-079 |
| UC-PRL-121 (new) | Change a pay change: complete a draft or correct a returned one, and send it | `PUT /api/v1/payroll/pay-changes/{id}` (`If-Match`) | `payroll.employee` | BR-PRL-042, BR-PRL-078 |
| UC-PRL-122 (new) | Discard a draft pay change | `POST /api/v1/payroll/pay-changes/{id}/discard` (`If-Match`) | `payroll.employee` | BR-PRL-078 |
| UC-PRL-123 (new) | Correct a returned staff document and send it again | `PUT /api/v1/payroll/staff-documents/{id}` (`If-Match`) | `payroll.employee` | BR-PRL-047, BR-PRL-078 |
| UC-PRL-051 (rev.) | A draft (`draft: true`); one open change per employee counting drafts and returned; `previous_amount` kept | existing | existing | BR-PRL-042, BR-PRL-078 |
| UC-PRL-052, 057 (rev.) | The new statuses and revisions | existing | existing | BR-PRL-042, BR-PRL-047 |
| UC-PRL-053 (rev.) | Refused when the value in force differs from `previous_amount` (`PRL_REQUEST_STALE`, L35534); an optional comment | existing | existing | BR-PRL-042 |
| UC-PRL-054 (rev.) | Becomes "Cerrar sin autorizar" (`RECHAZADO`, shown "No autorizada"; final); its note checked | existing | existing | BR-PRL-042, BR-PRL-079 |
| UC-PRL-059 (rev.) | Becomes "Devolver" (`DEVUELTA`, correctable by UC-PRL-123; V338 L38589) | existing | existing | BR-PRL-047, BR-PRL-079 |
| UC-PRL-006 (**retired**) | Replaced by UC-PRL-112; its endpoint is removed, its id never reused | — | — | BR-PRL-019 |
| UC-REP-004, UC-APR-001 (rev.) | The `PAYROLL_FILE_CHANGE` rounds counted in "Cambios de pago por aprobar"; the plan shown | existing | existing | BR-REP-008, BR-APR-001 |

### Rules
- **BR-PRL-077 (new; V338:Q6 reverses N-37; P2-4; L38615-38709).** Every change to a labour file is a request in one of the five scopes, proposed by a holder of `payroll.employee` with a reason (3 to 160 characters; optional for `LIBRO`) and authorised by another holder of `payroll_change.approve` (`PAYROLL_FILE_CHANGE` {1}). The request records the values in force it saw; a proposal with no change is refused (`PRL_FILE_CHANGE_NO_CHANGE`, L38661), and so is one whose seen values are no longer in force (`PRL_REQUEST_STALE`, L38635, L38641, L38651). The authorisation checks them again (`PRL_REQUEST_STALE`, L38680-38695) and applies the change at once. `CONTRATO` permissions or ISR method, `ORGANIZACION` and `LIBRO` are refused, at proposal and at authorisation, while a live ordinary or advance run of the file's frequency whose period contains the date is past `BORRADOR` (`PRL_FILE_CHANGE_RUN_LOCKED`, `params.run`; L38630, L38638, L38657, L38687). A `PAGO` change's details are set by the proposer and verified by the approver when BR-SUP-023's bars allow; otherwise they stay unverified. Only `ACTIVO` files take requests.
- **BR-PRL-078 (new; P2-5, P2-7).** A pay change, a file change, a staff document and a personnel movement may be saved as a draft (no effect, no round; discarded or completed by its proposer). Gerencia may return a pending request for correction (`DEVUELTA`, its round `REJECTED`), and a pay change or file change may be closed unauthorised (`NO_AUTORIZADA` or `RECHAZADO`, final, nothing applied). The proposer corrects a returned request or completes a draft and sends it: the same id, one revision more, the previous revision kept (`payroll_request_revision`), a new round. One open request per employee (pay changes) or per employee and scope (file changes) counts drafts and returned ones.
- **BR-PRL-079 (new; L34862-34865, L37036-37038, L38858).** A note returning or closing a request is required and is refused when it is shorter than 3 characters or says only "no", "no procede", "no autorizado/a", "rechazado/a", "devuelto/a", "denegado/a", "se negó", "sin motivo", "no aplica", "ninguno/a", "n/a", "pendiente" or "sin observación" (case and final punctuation ignored): `PRL_DECISION_NOTE_INVALID` (422).
- **BR-PRL-042 (rev.).** Drafts, return, close, one open counting drafts and returned, the stale check; "never withdrawn" removed.
- **BR-PRL-047 (rev.).** A document is returned for correction instead of rejected.
- **BR-PRL-019 (rev.).** A file changes only through BR-PRL-077; `employeeCode` no longer changes.
- **BR-SUP-023 (rev.).** The bank details may also be set by an authorised `PAGO` change and verified by its approver.

### Design
**ADR-0017 amendment 24** (PRL-0's draft): this slice adds the guard, `SubjectType.PAYROLL_FILE_CHANGE`, `PayrollFileChangeApprovalPlans` and the count in "Por atender".

**UC-PRL-041 (rev., HR-1):** the employer's IGSS number, once set, changes only by an `IDENTIDAD` request.

**Screens:** the file page's "Editar" opens a request per scope (five tabs as V338's), with the request's history; "Cambios de sueldo y prestaciones" (`nomCambiosGT`, route `/nomina/cambios`, existing `changes` folder) lists pay changes, file changes and documents with their drafts and returned rows.

**Errors (new):** `PRL_FILE_CHANGE_OPEN` (409, `params.change`), `PRL_FILE_CHANGE_STATUS_INVALID` (409, `params.status`), `PRL_FILE_CHANGE_NO_CHANGE` (422), `PRL_FILE_CHANGE_RUN_LOCKED` (409), `PRL_REQUEST_STALE` (409, `params.fields`), `PRL_DECISION_NOTE_INVALID` (422). `PRL_CHANGE_PENDING` and `PRL_CHANGE_STATUS_INVALID` keep their codes with the wider meaning.

The advisor reviews this slice before the merge (approvals).

### Stages
1. Migration (db-reviewer) with the subject's guard; UC-PRL-112..119; UC-PRL-006 retired (its tests move to UC-PRL-112/117).
2. Pay changes and documents: UC-PRL-120..123 and the revisions of 051..054, 057, 059.
3. "Por atender" and the plans screen.
4. Web.

**Specs:** `payroll.files.spec.ts` (edit → request), new `payroll.changes.spec.ts`, `apr.plans.spec.ts` (one more plan), `reporting.home.spec.ts` (the line's count). **Seeds:** none move.

### Touches the serial core and other tracks
- **Approval engine:** the subject's guard and plan (the registration is PRL-0's). **`partners`:** HR-1's `api` methods. **`reporting`:** UC-REP-004's count.
- **T-PRL-RUN:** RUN-4's monthly overrides (V3-C8) and RUN-3's entries (V3-C4) read `payroll_pay_change` and the flags; no shared write.

### Conflicts
None. BR-APR-002 (Confirmed) holds: the proposer never decides.

### Reversed answers
- **N-37** (`register.md:545`, "pay changes only"): every file change, in five scopes, needs Gerencia's authorisation and a reason (V338:Q6; V270 L34475-34540 had three scopes).
- **The approved T-PRL P3 list** (`register.md:573`; BR-PRL-042 "a change is never withdrawn", rejection final): drafts, return for correction and "No autorizada".

### Taken provisionally
- Every built file field is mapped to a scope (the table above); scheme, frequency, hire date, rest day, branch and project join V338's scopes.
- An authorised change applies at once; the run reads it at its next computation.
- `RECHAZADO` rows are shown "No autorizada" (no data migration).
- UC-SUP-013 (the partner screen) still changes an employee's name, CUI and bank details: its two-person bank verification stays the control, and the change is audited (closing it would need an interface `partners` declares and an error code outside `PRL_*`).

### What the user decides
None.

### V338 parity notes
- `LIBRO`'s employer NIT (`nit`) is the company's (org); worked days and ordinary hours are computed by the salary book (UC-PRL-033), not typed (L38598).
- V338's pay-change bundle (all concepts in one request, L35481-35520) stays ours, one change per concept.

---

## HR-4: Gerencia's decision board; the personnel annex

### Entities
Owner `payroll`, migration `prl_run_annex`.

**`payroll_run_annex`** (new): `run_id`, `submission` (1, 2, … per run), `folio` (the run's number and `-R<submission>`, L35597-35598), `annex` jsonb, `fingerprint`, `created_by`, `created_at`; unique `(tenant, run_id, submission)`; append-only.

**The annex** (L35570-35591): the declarations (kind, answer, by, at); the records (each registered or authorised movement of the control and each file "En expediente": kind, code, given names, surnames, dates, position, salary, extra bonus, permissions, adjustment, recorder, revision, whether out of the pay and why); the pay changes approved with an effective date in the period (before, after, from, proposer, approver, reason). The board has no table.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-124 (new) | Gerencia's board: every request waiting for her (pay changes, file changes, staff documents), with what to review | `GET /api/v1/payroll/decisions` | `payroll_change.approve` | BR-PRL-080 |
| UC-PRL-125 (new) | Decide several requests at once (authorise, return or close, each with its note) | `POST /api/v1/payroll/decisions` (`Idempotency-Key`) | `payroll_change.approve` | BR-PRL-080, BR-PRL-079, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-APR-002 |
| UC-PRL-126 (new) | A run's personnel annex as submitted, to read and print | `GET /api/v1/payroll/runs/{id}/personnel-annex` | `payroll.read` | BR-PRL-081 |
| UC-PRL-021, 048, 022 (rev.) | The submission freezes the annex; review and approval are refused when the annex rebuilt today differs (`PRL_ANNEX_CHANGED`, L35897) | existing | existing | BR-PRL-081, BR-PRL-030 |

### Rules
- **BR-PRL-080 (new; P2-6; L38798-38889).** A holder of `payroll_change.approve` decides several requests in one call, each named with its version: all are applied or none (`VERSION_CONFLICT` or the item's own code, with `params.item`); each item obeys its own use case (UC-PRL-053, 054, 058, 059, 117..120), its note by BR-PRL-079, a salary change's salary typed back (UC-PRL-053). The proposer's own requests are shown but not decidable.
- **BR-PRL-081 (new; P2-3; L35570-35591, L35897, L39139-39161).** Submitting an ordinary or advance run freezes its personnel annex; the review and the approval rebuild it and are refused if it differs. The annex prints with signature blocks "Preparó", "Revisó · Contabilidad", "Autorizó · Gerencia" and "Junta Directiva".
- **BR-PRL-030 (rev.).** The annex in the Statement.

### Design
**Internal interface `prl.hr.PersonnelAnnexes`:** `freeze(runId)` (called by UC-PRL-021) and `requireUnchanged(runId)` (UC-PRL-048, UC-PRL-022); the annex's recorders feed T-PRL-RUN's makers bar through `PersonnelControl.makers`. HR-4 writes the three calls into the run's services; T-PRL-RUN rebases.

**Screens:** the board in "Autorizaciones" (`payroll-approvals`, existing route `/nomina/autorizaciones`): one row per request, a choice (Autorizar, Devolver a RR. HH., Cerrar sin autorizar), the note, the salary typed back for a salary change, "Guardar decisiones (n)". The annex in the run's page and its print (letter, portrait).

**Errors (new):** `PRL_ANNEX_CHANGED` (409).

### Stages
1. Migration (db-reviewer), the annex and UC-PRL-126; the run's three calls.
2. UC-PRL-124, 125.
3. Web.

**Specs:** new `payroll.decisions.spec.ts`; `payroll.runs.spec.ts` (the annex). **Seeds:** none.

### Touches the serial core and other tracks
- **T-PRL-RUN:** UC-PRL-021, 048, 022 call the annex; RUN's makers bar reads it.

### Conflicts
None.

### Reversed answers
None.

### Taken provisionally
- The board covers pay changes, file changes and staff documents; benefit openings and applications keep their own page.
- An annex per submission; the latest is the one compared.

### What the user decides
None.

### V338 parity notes
- The board's checkbox "Verifiqué el sueldo y el respaldo" (L38815) is ours: the salary typed back.
- V338's per-person cases in the annex (L39157) are T-PRL-RUN's; this annex shows them once RUN adds them.

---

## HR-5: "Liquidaciones y finiquitos"

### Entities
Owner `payroll`, migration `prl_settlement_draft`.

**`payroll_settlement_draft`** (new; one per file, `ACTIVO` or `BAJA`; L39016-39022): `payroll_employee_id` (unique), `last_day` (on or after the hire), `cause` (`DESPIDO_INJUSTIFICADO`, `DESPIDO_JUSTIFICADO`, `DESPIDO_INDIRECTO`, `RENUNCIA`, `OTRA`, L38951), `severance_decision` (`SI`, `NO`, `PENDIENTE`), `basis` (3 to 200), and the typed figures (L38990-38994, less V338's wages, incentive and productivity, which the run pays: V338:Q10), cents unless stated: `aguinaldo_base`, `aguinaldo_paid`, `bono14_base`, `bono14_paid`, `vacation_carry_days`, `vacation_annual_days` (≥ 15 000), `vacation_used_days` (days in thousandths), `vacation_base`, `severance_base`, `average_months` (1 to 6), `aguinaldo_in_average`, `bono14_in_average`, `severance_paid_outside` (≥ 0); `saved_by`, `saved_at`; standard columns. Nothing computed is stored.

**Audit:** `payroll_settlement_draft.save`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-036 (new) | Save an employee's finiquito draft (computed and checked) | `PUT /api/v1/payroll/employees/{id}/settlement-draft` (`If-Match` once one exists) | `payroll.employee` | BR-PRL-082, BR-PRL-013, BR-PRL-011, BR-PRL-050 |
| UC-PRL-037 (new) | See an employee's finiquito draft and its computation, to print | `GET /api/v1/payroll/employees/{id}/settlement-draft` | `payroll.read` | BR-PRL-082 |
| UC-PRL-038 (new) | List the finiquito drafts | `GET /api/v1/payroll/settlement-drafts` | `payroll.read` | BR-PRL-082 |

UC-PRL-039 and 040 stay unused.

### Rules
- **BR-PRL-082 (new, provisional: V338:Q7; C-L1; L38951-39028).** A finiquito is a draft that posts nothing and pays nothing ("La baja efectiva, las retenciones finales y el desembolso requieren el cierre del expediente", L39007). From the typed figures it computes, in integer cents and exact arithmetic, each rounded half up once:
  - aguinaldo and Bono 14 earned in their cycle (1 December, 1 July; from the later of the cycle's start and the hire) = base × days to the day after the last day ÷ the cycle's days, less what was paid (refused when the paid amount exceeds it, `PRL_SETTLEMENT_INVALID` `APPLIED_EXCEEDS_EARNED`, L38967);
  - pending vacation days = carried + annual days × the fraction of the current anniversary year − used (refused below 0, `VACATION_NEGATIVE`), valued at base ÷ 30 per day;
  - with severance `SI`: (severance base × months + aguinaldo and Bono 14 in the average) ÷ months, times the years of service with the current year's fraction (L38981-38985), months 6 or the time worked when shorter (`MONTHS_INVALID`);
  - **the safety fix (V338:Q7; T-PRL D-2, `register.md:568`):** severance already paid in cash (every `PAGADA` `INDEMNIZACION` application of the file, BR-PRL-050, read by the server) plus `severance_paid_outside` is shown as a line and netted from the severance; the net may be negative, and is then flagged for the labour reviewer;
  - with `NO` the severance line is 0 and the paid severance still shows; with `PENDIENTE` the total is labelled a subtotal (L39014).
  Wages, the incentive bonus and productivity of the last days are **not** on the finiquito: the fortnight's run pays them up to the termination date (V338:Q10: the finiquito covers benefits only; V338 types them, L38990-38994). The draft prints with the signature lines of L39014. Related: BR-PRL-013 (formula as stated), BR-PRL-011 and conflict #40 (vacation by the day), conflict #41.
- **BR-PRL-013 (rev., Related only)** and **BR-PRL-011 (rev., Related only):** the finiquito; text unchanged.

### Design
**Exact arithmetic:** a fraction of days is kept as numerator and denominator (`BigInteger`) until the one rounding; vacation days in thousandths; the years of service as whole years plus days since the last anniversary over that anniversary year's days (29 February falls back to 28, L38957).

**Screen:** "Liquidaciones y finiquitos" (`nomLiquidacionesGT`; route `/nomina/liquidaciones`): pick an employee, the form in V338's four sections, the computed table (concept, base or period, earned, paid, pending) and "Imprimir proyecto de finiquito" (letter, portrait).

**Menu:** entry `payroll-settlements`, label "Liquidaciones y finiquitos", group `payroll`, permission `payroll.read` (T-UI places it; its id wins if it names another).

**Errors (new):** `PRL_SETTLEMENT_INVALID` (422, `params.reason`: `APPLIED_EXCEEDS_EARNED`, `VACATION_NEGATIVE`, `MONTHS_INVALID`, `BASE_MISSING`).

### Stages
1. Migration (db-reviewer), UC-PRL-036..038 with property tests of the arithmetic.
2. Web and print.

**Specs:** new `payroll.settlements.spec.ts`. **Seeds:** none.

### Touches the serial core and other tracks
None (no posting; reads benefit applications in its own module). A terminated employee's open salary advance (T-TRE's backlog note, `T-TRE.md`, TRE-1 "V338 parity notes") is not netted by the finiquito: it could read `payroll.api.SalaryAdvances` (declared by `payroll`, implemented by `purchasing`), left to the backlog with T-TRE's item.

### Conflicts
- **#41 (open, BR-PRL-013):** its row gains the finiquito's netting (no new row).
- **#40 (open, BR-PRL-011):** its row gains the finiquito's vacation by the day (no new row).

### Reversed answers
None. The 20-21 list's decision 9 (`register.md:1131`, finiquito out of slice 20) is fulfilled, not reversed: the manual entry still consumes the provisions.

### Taken provisionally
- One draft per file, overwritten by each save (V338 keeps one per employee, L39021).
- Drafts for `ACTIVO` and `BAJA` files.
- A negative net severance is shown and flagged, not refused.

### What the user decides
None.

### V338 parity notes
- V338 computes in floating point with `Math.round` (L38966, L38985): ours is exact (the money invariant).

---

## The labour reviewer's questions (`pending.md`, written by the build)
1. #48: may a person suspended by the IGSS on the cut-off date be left out of the fortnight, and may a typed backed adjustment replace salary ÷ 30 × days for suspensions and unpaid absences?
2. The finiquito: its causes, the severance base and months, vacation by the day with at least 15 days a year, and netting severance paid early (#40, #41).

## Menu entries
Ids are T-UI's contract (T-UI U1, "The Nóminas group"); this track declares each `MenuEntry` with `group: 'payroll'` in the payroll area's menu file and never edits `rail.ts`.

| Id | Label | Group | Slice | Permission (`anyOf`) |
|---|---|---|---|---|
| `payroll-hires` | Altas (child of "Proceso") | `payroll` | HR-1 | `payroll.read`, `payroll.employee` |
| `payroll-terminations` | Bajas (child of "Proceso") | `payroll` | HR-1 | `payroll.read`, `payroll.employee` |
| `payroll-suspensions` | Suspensiones del IGSS (child of "Proceso") | `payroll` | HR-1 | `payroll.read`, `payroll.employee` |
| `payroll-staff-control` | Control de personal (fifth child of "Proceso", reconciled 2026-12-19) | `payroll` | HR-2 | `payroll.read`, `payroll.employee` |
| `payroll-changes` | Cambios de sueldo y prestaciones | `payroll` | HR-3 | `payroll.read` |
| `payroll-approvals` (built) | Autorizaciones: the board's rows added | `payroll` | HR-4 | as built |
| `payroll-settlements` | Liquidaciones y finiquitos | `payroll` | HR-5 | `payroll.read` |
| `labour-files` (built) | Expedientes y sueldos | `payroll` | — | as built |

## Slice order and waits
The binding order is RECONCILE.md's "The merge queue". For this track:
- **PRL-0** is the first serial merge (registration, file columns, the HR seams).
- **HR-3 → HR-5** run on a second branch from PRL-0 and merge when green (no run-service file; HR-3's guard is amendment 24). HR-3 retires UC-PRL-006's PATCH: its own tests move to UC-PRL-112 and 117; T-PRL-RUN's tests set the flags through a test-support fixture, never the PATCH.
- **HR-1** merges after T-PRL-RUN's RUN-1 (it rewires RUN-1's UC-PRL-022 and replaces the `PersonnelMovements` no-op; the `RETIRAR_*` tests of RUN-1 land with it). Its stage 4 waits for T-TRE's stage 1 (the second serial merge).
- **HR-2** follows HR-1 in its own slot (the gate changes every run fixture), before RUN-2.
- **HR-4** follows HR-2 and HR-3, after RUN-4.
- Migration stamps: RECONCILE.md, "Migration stamps" (each slice re-stamps at its final rebase).

**Module edges.** No new edge: `payroll` calls `partners.api.Employees` down an existing edge; every interface between HR and RUN is internal to `payroll`; nothing goes in `app`.

## Ids
- **UC-PRL:** 036..038 and 100..126 taken; 039, 040, 127..129 free. UC-PRL-006 and UC-PRL-009 retired.
- **BR-PRL:** 070..082 taken; 083..089 free.
- **Open conflicts:** #48 and #50 taken (#49 not opened, V338:Q10); #51, #52 free.
- **ADR-0017:** amendment 24 (`PAYROLL_FILE_CHANGE` {1}) this track's; 23 is T-PRL-RUN's, 25..27 T-ASOC's; the salary advance needs none (T-TRE: `PAYMENT`).
- **TC:** TC-PAY-073-02 (HR-1 stage 4). The shared payroll use cases' TC numbers: RECONCILE.md, "TC blocks".
- **Permissions:** none new; `payroll_change.approve` and `payroll.employee` widen (`PERMISSIONS.md:242`, `:250`).
- **Errors (`PRL_*`):** 17 new, listed per slice (HR-1 six, HR-2 three, HR-3 six, HR-4 one, HR-5 one).

## Build log (provisional)

- 2026-12-19, PRL-0: the HR seams take session user ids as `UUID` (the approvals' own convention) and `PayFrequency` for `frequency`; `heldEmployeeIds` is a `Set<UUID>` of `payroll_employee` ids. `RegisteredMovement` (`id`, `kind` as a text, `payrollEmployeeId`, `recordedBy`) and `PersonnelRoster`, `RosterEntry`, `RosterExclusion` are minimal shapes HR-1 and HR-2 may extend (additive); the list fixed the method names and arguments only.
- 2026-12-19, PRL-0: `PersonnelControl.roster` of the no-op throws `UnsupportedOperationException` instead of answering an empty roster (an empty roster would pay nobody without a word; nothing calls it before HR-2).
- 2026-12-19, PRL-0: only ADR-0017 amendment 24 (HR-3's `PAYROLL_FILE_CHANGE`) is written into the ADR by this slice, status Proposed; amendments 23, 25, 26 and 27 are written by RUN-1, ASOC S4 and S5 when they merge (RECONCILE.md, section 3), though the registration migration already admits their subjects.
- 2026-12-19, PRL-0: the permissions and the ISR method are optional on a create (absent or `null` gives `false`, `false`, `AUTOMATICO`) but never null on a patch (`REQUIRED`); the licence status `NO` with a licence number is `NOT_ALLOWED_VALUE` on the field the request changed (the number when only it changed).
- 2026-12-19, PRL-0: the web stage (the file page and the open and edit dialogs showing the fields, `payroll.files.spec.ts`) is not built in this run; the backend, the use cases and the rules are.
- 2026-12-19, PRL-0: `RegV270CodesDatabaseTest` counted exactly 54 roles; it now asserts at least 54, and `RegV338CodesDatabaseTest` holds the exact count (55).
- 2026-12-19, PRL-0 (db-reviewer): RUN-2's recall of a `PAYROLL` round needs more than the registration: `approval_step_guard` (hardcodes the four withdrawable subjects) and `approval_round_withdrawn_check` (V20261207235500) must be restated by RUN-2's migration from their newest text; the registration header says so. The demo seed `170_demo_payroll.sql` now inserts its files with both contract permissions `true` (existing databases get `true` from the migration), so RUN-3's guards pay the demo's overtime and productivity.
- 2026-12-19, HR-3 stage A: only the proposer may correct (PUT) or discard a request: another user, an administrator included, gets `AUTH_FORBIDDEN` with `params.reason` `NOT_PROPOSER`, so `proposed_by` never changes and the segregation of duties holds through every revision. Conservative: the list does not say who may edit a returned request.
- 2026-12-19, HR-3 stage A: the run lock follows BR-PRL-077's narrower text, not "the whole CONTRATO": it holds `overtimeAllowed`, `productivityAllowed` and `isrMethod` of CONTRATO and every field of ORGANIZACION and LIBRO while an ORDINARIA or ANTICIPO run of the file's frequency is past BORRADOR (EN_REVISION to PAGADA) and its period holds today (Guatemala); IDENTIDAD, PAGO and the rest of CONTRATO are never locked. A draft takes no lock; it is checked when sent and again when authorised.
- 2026-12-19, HR-3 stage A: a draft takes its `FI-YYYY-NNNNNN` number when first saved (a discarded draft keeps it, as a discarded run keeps its number); the series is `FI`, which widens BR-NUM-002 and is Open conflict #50 until the user decides (the table is closed to MOV and `EM-` until HR-1).
- 2026-12-19, HR-3 stage A: a second PENDIENTE change of the employer's IGSS number, on any file, is refused with `PRL_FILE_CHANGE_OPEN` and the other request's id (a draft of it is allowed): the number is one per company, so two pending changes could never both apply.
- 2026-12-19, HR-3 stage A: a bank account number shown in a request is masked to `****` and its last four characters unless the reader holds `employee.update`, `employee.verify`, `payroll.employee` or `payroll_change.approve` (BR-SUP-023); the audit event always masks it; the CUI is shown whole, as the employee record shows it to a reader of payroll.
- 2026-12-19, HR-3 stage A: authorising a PAGO request writes the bank details as the proposer (`bankDetailsSetBy`) and then verifies them as the approver; when UC-SUP-014 bars the verification (the approver is the employee's own user, the employee is inactive) the authorisation still succeeds and the answer says `bankVerified: false`, so a person is never stuck on a request they cannot verify.
- 2026-12-19, HR-3 stage A: the minimum wage is checked when a CONTRATO request is sent and again when it is authorised (a new work centre or activity against the salary in force today); the note of a return or a close must be 3 characters or more and not one of a short list of stock phrases (BR-PRL-079, case, accents and final punctuation ignored); the list is in `DecisionNotes` for the other requests of stage B to reuse.
- 2026-12-19, HR-3 stage A: the plans screen shows a twenty-third plan (`PAYROLL_FILE_CHANGE`); its label (`auth.plans.subject.PAYROLL_FILE_CHANGE`, `plan-texts.ts`) and the count of `web/e2e/apr.plans.spec.ts` (22 to 23) are left to HR-3's web stage, which this run does not touch.
- 2026-12-19, HR-3 stage A (open, not fixed): a PAGO request that changes an existing bank account number must carry the whole current number as `before` (the stale check compares it whole), but the employee record shows the number whole only to holders of `employee.update` or `employee.verify`; a proposer holding only `payroll.employee` cannot read it, so the web stage must either give the proposer the number (a read in the file-change prefill) or the stale check must compare the last four characters for that field. Left to the orchestrator; setting new bank details (before all null) works.
- 2026-12-19, HR-3 stage B: the note of a return or a close stays in `reject_reason` (tied to the REJECT step's reason as before) on both tables; the new `payroll_pay_change.decision_note` holds only the optional comment of an authorisation (field `note` of the approve body, 300 characters). One column per meaning, no duplicate.
- 2026-12-19, HR-3 stage B: the response's `previousAmount` stays the live read of the value in force; the stored `previous_amount` (the value the proposer saw) is used only for the stale check and is not exposed. The stale check compares at the applied date and only for SUELDO, COMISION, BONO_EXTRA, INCENTIVO_PRODUCTIVIDAD and CUOTA_ASOCIACION; PRESTAMO and COTIZACION_INCENTIVO have no previous value and are skipped. It is mostly a backstop: the one-open rule already stops concurrent proposals, so it fires on an owner-role or legacy change.
- 2026-12-19, HR-3 stage B: a draft carries the full shape of its kind (the table's shape check is unchanged) and takes only the day checks (file active, the 1st or 16th, not before the hire); the minimum wage, the loan's instalment and the like are checked at the send. A staff document has no draft (BR-PRL-078's text allows one; the build gives the return and the correction only).
- 2026-12-19, HR-3 stage B: "pending" stays PENDIENTE only for the run's submission refusal (`PRL_CHANGES_PENDING`), the file page's `pendingChange` and the pending counts: a draft or a returned change does not hold a run (conservative; the owner decides whether a returned one should).
- 2026-12-19, HR-3 stage B: the existing endpoints `POST .../pay-changes/{id}/reject` and `.../staff-documents/{id}/reject` keep their path and their `reason` field; the first is now "Cerrar sin autorizar" (RECHAZADO, final), the second "Devolver" (DEVUELTA). The cap goes from 200 to 300 characters and the note is checked by BR-PRL-079 (`PRL_DECISION_NOTE_INVALID`, 422). The new return of a pay change is `POST .../pay-changes/{id}/return` with `note`.
- 2026-12-19, HR-3 stage B: UC-PRL-121's body may carry `kind` but it must equal the change's (`NOT_ALLOWED_VALUE`); `draft: true` on a DEVUELTA change is `NOT_ALLOWED_VALUE` on `draft`. A DEVUELTA change or document has no way out but a send (no discard): it holds the employee's one open slot until corrected or, for a document, never; to be decided with the owner.
- 2026-12-19, HR-3 stage B: a staff document is corrected only by its recorder (`AUTH_FORBIDDEN`, `params.reason` `NOT_RECORDER`); its `salaryAdjustment` (AUSENCIA_SIN_GOCE only, 0 to 100 000 000 cents) is settable only through UC-PRL-123 in this stage: the INSERT grant on the column is left to HR-1 (UC-PRL-055/056 recording). A DEVUELTA document still counts as live in the overlap check.
- 2026-12-19, HR-3 stage B: the refusal of SUSPENSION in UC-PRL-056 (400 `NOT_ALLOWED_VALUE` on `kind`, and the guard) is pulled forward from HR-1 because BR-PRL-047's revision demands it. It BREAKS two web e2e specs that record `SUSPENSION` through the API: `web/e2e/payroll.files.spec.ts` (line 310) and `web/e2e/payroll.attendance.spec.ts` (line 188); they must record AUSENCIA_SIN_GOCE instead. The backend tests that recorded it were re-pointed likewise.
- 2026-12-19, HR-3 stage B: the migration backfills `previous_amount` of the existing PENDIENTE changes from the value in force at their date (FORCE lifted and the guard disabled for that one statement, restored in the migration); the e2e helper `resolvePending` (`web/e2e/support/payroll.ts`) rejects a pending document with `Prueba e2e`, which now returns it (DEVUELTA) instead of closing it: it no longer blocks a run (not run here).
- 2026-12-19, HR-3 stage B: `DecisionStatus` is split into `PayChangeStatus` and `DocumentStatus` (the web does not reference it); the audit actions are `payroll_pay_change.draft/.update/.send/.discard/.return/.reject` and `payroll_staff_document.return/.update`.
- 2026-12-19, HR-3 stage A security fixes (coordinator's review): a `PAGO` approval verifies the bank details only when the approved change carried the account number and the approver holds `employee.verify` (`Employees.verifyBank(id, actor, mayVerify)`); `bank_details_set_by` stays the proposer's. Account numbers show whole only to `employee.update` / `employee.verify` holders; the approver of a `PENDIENTE` request also sees its `after` number (to authorise and verify it), never the `before` number, and not after the decision; audit events always mask it.
- 2026-12-19, HR-3 stage A (settles the open PAGO item above): the stale check accepts the masked form of the account number in force (`****` and its last four) as `before`, so a proposer who cannot read the number whole can still change it; the last four characters are the whole comparison for that one field (TC-PRL-112-11). Also fixed: the response's `bankVerified` was read only when `bankName` changed.
- 2026-12-19, HR-3 stage C: the endpoint `PATCH /api/v1/payroll/employees/{id}` (UC-PRL-006) is kept with no screen: backend tests (`FileChangeApiTest`, `LabourFileApiTest`, `PostAssignmentApiTest`, `PayrollAdvanceApiTest`) and `web/e2e/support/payroll.ts` (`setPaymentMethod`) still use it as a fixture; UC-PRL-006 is "retired in the web" in its Implementation Status, with no change to its heading, table row or `openapi.json`. The owner decides whether a later cleanup removes it with its tests.
- 2026-12-19, HR-3 stage C: `RECHAZADO` is shown "No autorizada" for every pay change and document that carries it (old rows too), and a file change's `NO_AUTORIZADA` the same; the approve buttons keep "Aprobar" (the e2e specs and the labels of the other approval screens say so), the decision's note is the dialog's "Comentario" (optional, up to 300 characters).
- 2026-12-19, HR-3 stage C: the optional comment of an approval is taken by a payroll-local `CommentDialog` and, for a SUELDO change, by a field of the existing `ApproveDialog`; the shared `ConfirmDialogService` (in the initial bundle) is untouched. BR-PRL-079 lists refused stock phrases, not suggested ones, so the note dialogs offer no quick choices.
- 2026-12-19, HR-3 stage C: the open file-change requests on a file's page come from `GET /api/v1/payroll/file-changes?employeeId=` (the file's `pendingChange` is a pay change only); the page `/nomina/cambios` reads up to ten pages of 200 per kind (pay changes, file changes, staff documents) and filters on the screen; `?estado=PENDIENTE,...` starts its status chips, and the home line "Cambios de pago por aprobar" (`PAYROLL_CHANGE_APPROVAL`, which counts file changes too, TC-REP-004-24) and the plan subject `PAYROLL_FILE_CHANGE` open it.
- 2026-12-19, HR-3 stage C: the account-number field of the PAGO scope starts empty (a hint shows the number in force as the API returns it, masked for a reader without `employee.update`); left empty it means "unchanged"; a masked value is only ever sent as `before`. A scope whose record the reader cannot read (`employee.read` or `payroll.read` missing) shows its fields disabled and sends none of them.
- 2026-12-19, HR-3 stage C: a DEVUELTA pay change or document has no "Descartar" and a document has no draft (the backend's choice in stage B); the correction dialog recomputes `before` from the values in force at the moment it opens, so a request that went stale while returned is refused with `PRL_REQUEST_STALE` and its fields named.
- 2026-12-19, HR-3 stage C: SUSPENSION stays in the document list as a historical kind ("Suspensión (histórica)") but is no longer offered by the dialog; the two e2e specs that recorded it (`payroll.files.spec.ts`, `payroll.attendance.spec.ts`) record AUSENCIA_SIN_GOCE instead; the series count of the numbering screen is 45 (the series `FI`), the plans count 23.
- 2026-12-19, HR-3: UC-PRL-006 removed on the server (settles the stage C entry that kept it): `PATCH /api/v1/payroll/employees/{id}` (`updateLabourFile`), `LabourFilePatch` and `LabourFileService.update` are gone; TC-PRL-006-01..09 moved to TC-PRL-112-12..14 and TC-PRL-117-10 or to the existing 112 and 117 cases (the table in UC-PRL-006), the four test classes set a field through `FileChangeFixtures` (propose and authorise, or the owner role where a request of the scope is already open), and the e2e `setPaymentMethod` proposes a `PAGO` request as HR and authorises it as the finance manager. `employeeCode` has no scope and no longer changes; the taken-code refusal of the patch has no twin. A refused value comes back with `before` and `after` `REQUIRED` as well as the field's own `after.<field>` error (the reader leaves the refused value out); the moved tests compare the `after.` errors only.
- 2026-12-19, HR-5 stage 1: the day counts: the aguinaldo and Bono 14 cycle and the vacation anniversary year are those that hold the LAST day (as V338, L38961-38972), the days counted through the last day (to the day after); the service years are counted to the day after (L38956-38958): on the eve of an anniversary vacation takes the whole year and service the whole years. Exact fractions to one rounding, half up; the vacation is valued from the exact fraction, not from the days already rounded to thousandths (which are shown rounded half up). Written in BR-PRL-082.
- 2026-12-19, HR-5 stage 1: V338's tolerance on the months of the average is kept in integers (months at most 12 x years of service + a tenth of a month, and exactly 6 once six months from the hire have run; L38975): `10 x months x yearDays <= 120 x (years x yearDays + days) + yearDays`. `MONTHS_INVALID` and `BASE_MISSING` (severance base 0) apply only with `SI`; `BASE_MISSING` covers nothing else (a vacation base of 0 just values the days at 0).
- 2026-12-19, HR-5 stage 1: order of refusal as V338's: `APPLIED_EXCEEDS_EARNED` (aguinaldo, then Bono 14), `VACATION_NEGATIVE` (refused on the exact fraction below 0; V338's -0.00001 tolerance goes), `MONTHS_INVALID`, `BASE_MISSING`; the first one is answered, with `params.concept` for the first.
- 2026-12-19, HR-5 stage 1: MONEY CALL for the labour reviewer: with the decision `NO` and severance already paid (cash or outside) the severance line is 0 earned, the paid shows, the net (pending) is NEGATIVE and flagged `needsReview`, and the total is the sum of every line's pending, so it falls by that amount (an overpayment relative to the decision is never hidden or clamped). With `PENDIENTE` nothing is netted (the line's pending is 0, the paid still shows) and the total is a subtotal. A negative net with `SI` is the same: saved and flagged, never refused.
- 2026-12-19, HR-5 stage 1: the paid severance is every `PAGADA` `INDEMNIZACION` application of the file whatever its date (one cycle that never closes); `AUTORIZADA`, `PENDIENTE` and `ANULADA` ones are not netted.
- 2026-12-19, HR-5 stage 1: PUT's version (settled by the coordinator's review, API_CONVENTIONS.md): the first save has no `If-Match`; with a draft present a missing `If-Match` is `VERSION_REQUIRED` (428) and an older one `VERSION_CONFLICT` (412, `params.current`); two first saves at once, serialised by the file's lock, end in 412, and an `If-Match` with no draft is 412 with `current` 0. GET with no draft is 404 (the web shows the empty form); a stored draft that no longer computes (the hire moved earlier) answers 200 with `computation` null and `computationError` (a fifth reason `LAST_DAY_BEFORE_HIRE` exists for that read only).
- 2026-12-19, HR-5 stage 1: bounds (the database's checks, so the arithmetic has a defined maximum): bases, paid amounts and averages 0 to Q1 000 000.00, severance paid outside 0 to Q10 000 000.00, days carried and used 0 to 1 000 days, annual days 15 to 365, last day 2000-01-01 to 2199-12-31; the column `saved_by`/`saved_at` duplicate `updated_by`/`updated_at` (the list names them), the guard keeps them equal. The audit event leaves the free-text `basis` out. The list's total is recomputed per row in memory from one grouped read of the page's paid severance.
- 2026-12-19, HR-5 stage 2: the first save sends no `If-Match` but the generated `saveSettlementDraft` is tagged with the file's id, and the picker's list teaches the interceptor the file's version, which it would send (a `412`, `current` 0). A small, general change in `core` (`resource-versions.ts`, spec, `web/CLAUDE.md`): a caller-set empty `If-Match` means "no version" and is removed; the form sends it empty on the first save and the draft's version after. The owner may prefer the backend to read a missing header and a file-versioned one alike; nothing else changes.
- 2026-12-19, HR-5 stage 2: the button says V338's and UC-PRL-036's "Calcular y guardar proyecto" (the brief said "Guardar borrador"); the draft's list is a side panel (25 a page, newest first, `?empleado=` opens a row), the picker lists active and terminated files (a finiquito is the usual case of a `BAJA` file).
- 2026-12-19, HR-5 stage 2: V338's four sections are three here plus the exit data: "Pagos pendientes hasta la baja" is dropped (V338:Q10); `severancePaidOutside` has no V338 label, it sits in the severance section as "Indemnización ya pagada fuera del sistema". The defaults are V338's (15 days, 6 months); money, days and months are all required (V338 asks for zeros).
- 2026-12-19, HR-5 stage 2: the paper is rendered only from the last saved answer, never from the form's controls; its company name is the session's tenant name; the date line is the day of printing (no DPI: the answer has none); the "Retenciones, neto, fecha, referencia" lines, the signature lines and the notary line of V338 L39014 are print-only (`.print-only`); the draft notice ("no registra partidas contables ni paga nada") and the review notice show on screen and on paper; no figure is shown that the answer does not carry (the vacation's daily base is not shown, its monthly base is).
- 2026-12-19, HR-5 stage 2: a `412` keeps what was typed and offers "Cargar el proyecto vigente" (the page loads the file and its draft again, which replaces the form); a draft that no longer computes shows its reason in place of the table and disables "Imprimir proyecto de finiquito".
- 2026-12-19, HR-5 stage 2: the audit log knows the action `payroll_settlement_draft.save` and its entity ("Proyecto de finiquito"); no record text or field labels (the event's detail has none the web could name). The e2e specs open a file each (a draft cannot be deleted, so it stays with its retired file) and net severance with "paid outside the system", never a paid benefit application (that posts money no spec can undo).
- 2026-12-19, HR-1 stage 1: the file guard's BAJA arm keeps today's rule (UC-PRL-009 still ends a file with no movement); "ACTIVO to BAJA only with an AUTORIZADA Baja" is restated by stage 3 when UC-PRL-009 is retired. Stage 3 must authorise in the lock order file, then movement (backend/CLAUDE.md).
- 2026-12-19, HR-1 stage 1: an Alta's extra bonus is a `BONO_EXTRA` concept with `movement_id` and no approved change (`change_id` is now nullable); a correction updates its amount and start, dropping it sets the amount to 0.
- 2026-12-19, HR-1 stage 1: an Alta's correction updates the opening `INGRESO` salary row by a guarded UPDATE (new column grant on `valid_from` and `monthly_salary`, allowed only for an `ALTA_REGISTRADA` file); order: a later hire date writes the salary first, an earlier or equal one the file first. The database does not write a revision for the money alone (the movement's revision row keeps the values before each correction).
- 2026-12-19, HR-1 stage 1: the movement carries `employer_igss_number` (null when the settings already hold one): with no number in the settings the first Alta supplies it and every later REGISTRADA Alta must repeat it (`PRL_EMPLOYER_IGSS_MISMATCH`).
- 2026-12-19, HR-1 stage 1: a draft has no period or dates, an Alta draft has no employee and a Baja draft holds its file; the `MOV` number is taken at the first save; saving or completing a draft keeps revision 1; discarding a draft takes no reason; withdrawing a registered movement needs a reason (3 to 300, stock phrases refused with `PRL_DECISION_NOTE_INVALID`).
- 2026-12-19, HR-1 stage 1: a whole-body correction keeps the file's defaulted fields when omitted and clears omitted optional ones; a known employee with a cheque Alta keeps its bank details; the partner's bank details are written only when they differ (so a verification is not cleared for nothing).
- 2026-12-19, HR-1 stage 1: permissions: a non-draft Alta needs `employee.create` for a new CUI or `employee.update` for a known one; a correction needs `employee.update` only when the name, CUI or bank details change; only the recorder corrects, withdraws or discards (`AUTH_FORBIDDEN` with `reason NOT_RECORDER`). The partner's name is the given names and the surnames joined by a space and may not pass 200 characters.
- 2026-12-19, HR-1 stage 1: `MENSUAL_ANTICIPO` files take a movement in the Q1 or the month period (the earliest open one that holds the date); the frequency defaults to the company's; the period-close unpaid-pay check also leaves out `ALTA_RETIRADA` files.
- 2026-12-19, HR-1 stage 1: the new unique index on the IGSS number (employee and IGSS number held by one live file) does not backfill: a database that already holds duplicates fails the migration loudly. The initial `ACTIVO` load and a withdrawn Alta's file are exempt from the employee index only for `ALTA_RETIRADA`. (Superseded by the stage 1 review line below: the migration no longer fails.)
- 2026-12-19, HR-1 stage 1: db-reviewer's blockers applied (a suspension's end date is required by the check; an Alta needs its `INGRESO` salary to register and to become active; a deferred trigger keeps an authorised or withdrawn Alta and its file together). Left for stage 3: authorisation of a run checks only the approved round (not that the run is live), the novelty status of the period is not checked by the database (the application's window decides).
- 2026-12-19, HR-1 stage 1: the company export leaves out the four `proof_*` columns of `payroll_personnel_movement` (the engine reads a column named "proof" as a secret; the proof file itself is served by UC-PRL-103, stage 2).
- 2026-12-19, HR-1 stage 1 review: the IGSS unique index never fails the migration: with no number shared among files not withdrawn it covers them all, else only the files created from the migration's instant on (the application's check reads every file); no backfill or rewrite (TC-PRL-100-14, 100-15).
- 2026-12-19, HR-1 stage 1 review: `payroll_personnel_movement.draft_data` (an Alta draft's typed values, the whole bank account among them) is left out of the company export; audit events and revision snapshots already carry the account masked (TC-PRL-100-16, ExportCoverageTest).
- 2026-12-19, HR-1 stage 2: the proof's key is kept in `proof_key` as the register's object key (`t/<tenant>/payroll-suspension-proof/<user>/<fileId>`); the download reads the `stored_file` id from its last segment (no new column or foreign key, so no migration for it). The upload's owner is the person who asked (`ownerId` = user id, as UC-PAY-035's supplier owns a support), so only that person can attach it.
- 2026-12-19, HR-1 stage 2: the upload carries no file name, so UC-PRL-103 and 104 take an optional `proofName` (1 to 100 characters); absent, the name is `respaldo-<mov number>.<pdf|jpg|png>`. The answer's `proof` is `{ name, mime, size }` (`mime`, as stage 1's model).
- 2026-12-19, HR-1 stage 2: a correction of a registered suspension keeps its proof when no `uploadId` is sent and a draft's completion requires one; a replaced proof's `stored_file` stays `ATTACHED` and the revision snapshot names its file id (`proofFileId`), never the key. Nothing releases a proof, a withdrawn movement's included.
- 2026-12-19, HR-1 stage 2: the adjustment's bound ("salary in force") is the monthly salary in force on the day of recording (the opening salary when none has started yet), for a suspension and for an `AUSENCIA_SIN_GOCE` document, on recording and on a returned document's correction (UC-PRL-123's former 100 000 000 cap stays as the column's).
- 2026-12-19, HR-1 stage 2: a suspension belongs to the earliest open period of the file's frequency that `dateFrom..dateTo` overlaps (`MovementWindow.resolve(..., until)`); a file's hire date is the earliest `dateFrom` (`PRL_MOVEMENT_DATE_INVALID`). The `FILE_TOO_LARGE` of the confirm cannot be reached through a presigned link (the store signs the declared length), so it is the ask's refusal in practice; the attach's own check stays as defence in depth.
- 2026-12-19, HR-1 stage 2: UC-PRL-056's refusal of `SUSPENSION` was already built by HR-3 (a `400` field error `NOT_ALLOWED_VALUE` on `kind` and the document guard): no change. The run's effect of a registered suspension (the drop of a `SALARIO_FIJO` person, a guard paid up to the start, the prorated adjustment of a suspension or an `AUSENCIA_SIN_GOCE` document) is NOT built: it is HR-2's roster and T-PRL-RUN's (the seam: `PayrollRunComputation.files()` for the selection, `StaffDocumentService.approvedDays` and `PayrollCalculator`'s `absenceDays` for the deduction).

- 2026-12-19, HR-1 stage 3 (coordinator note): the IGSS index's predicate depends on the migration instant on a database that already held a number twice, so the schema differs between databases; kept provisional (exact predicate and NOTICE text in db/SCHEMA_NOTES.md); wave-end batch: correct the duplicates through IDENTIDAD file changes, then one migration restating the full index.

- 2026-12-19, HR-1 stage 3: RECONCILE's "TC-PRL-022-30..34" for HR-1 is stale (RUN-1 already uses 30..47, RUN-4 reserves 50..54); HR-1 stage 3 uses TC-PRL-022-55..59.
- 2026-12-19, HR-1 stage 3: the seam carries the approver's right to verify bank details explicitly (coordinator's review, 2026-12-20): `authoriseWithRun(..., mayVerify)` and `authoriseForCase(..., mayVerify)`, the flag being `employee.verify` among the session's permissions, computed by `PayrollRunService.approve` and `PayrollHeldCaseService.release` from the session they already hold (as HR-3's `FileChangeService` passes it to `Employees.verifyBank`); `MovementAuthorisation` no longer reads the request session. The bars of BR-SUP-023 (the recorder and the linked user cannot verify) stay in `Employees.verifyBank`.
- 2026-12-19, HR-1 stage 3: the list's "employer IGSS number set once" is built only as far as: the first authorised Alta with a number writes it when the settings hold none and never replaces one; `PUT` of UC-PRL-041 still accepts a change of a non-empty number (refusing it would break TC-PRL-041-06 and HR-3's own write). To decide whether the PUT should refuse.
- 2026-12-19, HR-1 stage 3: a Baja's date may not be before the latest of the hire date, any salary's start (every kind, `CASO` included) and any post's start or end (`PRL_MOVEMENT_DATE_INVALID`, `params.min`), checked at recording, at correction and again at the approval; one overtaken in between makes the approval fail whole (the run stays `VALIDADA`, the recorder withdraws or corrects after the return).
- 2026-12-19, HR-1 stage 3: the database also requires an authorised Baja's `effective_from` to equal the file's `termination_date`, and a Baja ends the file's open post on its date.
- 2026-12-19, HR-1 stage 3: withdrawing an Alta (UC-PRL-105 or a case) ends the file's open post assignment on its own start date, so a withdrawn hire is not left with an open post (db-reviewer note).
- 2026-12-19, HR-1 stage 3: lock order of the authorisation is the backend's: period, run, files in id order, movements in id order, then the partner and the settings row (the list's Design text says movements then files); a movement is written `AUTORIZADA` before its file moves because the file guard looks for it.
- 2026-12-19, HR-1 stage 3: an Alta is authorised even if the settings' number was set between its registration and the approval (the settings' number wins); a state mismatch at authorisation (Alta file not `ALTA_REGISTRADA`, Baja file not `ACTIVO`) fails the approval as an invariant breach (`check`).
- 2026-12-19, HR-1 stage 3: attendance excludes `ALTA_RETIRADA` files (an `ALTA_REGISTRADA` file was already accepted; the check had no status test); a post is taken for `ALTA_REGISTRADA` too (`LabourFileService.locked`, the guard).
- 2026-12-19, HR-1 stage 3: a `RETIRAR_ALTA` case end to end cannot be tested through the API (an Alta has no run line before HR-2's roster); TC-PRL-022-59 calls the seam directly.
- 2026-12-19, HR-1 stage 3: the tests that only need an ended file use `TerminationFixtures` (owner role, `payroll_employee_guard_tg` disabled); the real flow is TC-PRL-022-55..58. The e2e `retire()` no longer ends a file (the endpoint is gone): files stay active, which later specs' payrolls may take; the stage-5 specs should end them with a Baja through `payroll.movements` if a payroll spec needs it.
- 2026-12-19, HR-1 stage 3: the file page's status tag shows `ALTA_REGISTRADA` and `ALTA_RETIRADA` (labels added to `payroll.status`); the movement screens are stage 5.
- 2026-12-20, HR-1: the employer IGSS number's UC-PRL-041 PUT stays as is (a change goes through HR-3's approved IDENTIDAD flow); an Alta only sets it while empty; provisional (coordinator, 2026-12-20).
- 2026-12-20, HR-1 stage 5 (web): the three screens are one page (`MovementsPage`, `/nomina/personal/:kind`, `altas|bajas|suspensiones`; any other value shows the page's own "not found" state, the shell's `**` would send it home); HR-2's literal `personal/control` is declared before it. The Alta's form is a large dialog (not a page), with a "discard the changes?" confirmation on Cancel when it is dirty.
- 2026-12-20, HR-1 stage 5: the default fortnight is the newest period the API lists (not computed from the runs) and the frequency filter defaults to all; both are in the URL (`?periodo=&frecuencia=`). The drafts have no period, so the page asks for them in a second query (`status=BORRADOR`, no period) and shows them first, whatever fortnight is selected.
- 2026-12-20, HR-1 stage 5: the list item carries the employee's code but no name, and an Alta draft has no employee: the page reads each name with `getLabourFile` (cached per id) and shows "Sin empleado todavía" for a draft. Backend gap, not blocking: a `employeeName` on the list item would save the calls.
- 2026-12-20, HR-1 stage 5: a bank account the API returns masked (`****NNNN`, to a reader without `employee.update` or `employee.verify`) is never prefilled nor sent: the field is empty with a hint, and a transfer needs the whole number again to correct an Alta. Edge: a `payroll.employee` holder who cannot read the account and does not know it cannot correct a transfer Alta; withdrawing and recording it again is the way out. A draft re-saved after the account came masked loses the typed account.
- 2026-12-20, HR-1 stage 5: a suspension draft holds no proof (UC-PRL-103), so the proof is asked, uploaded and sent only when the movement is registered or completed; a `PUT` to the store keeps the same `uploadId` across retries and the `Idempotency-Key` is renewed after a 4xx (`IdempotencyKey`). Type (PDF, JPEG, PNG) and 1 MB are checked in the web first.
- 2026-12-20, HR-1 stage 5: the employer's IGSS number is asked only while the company's settings hold none (read with `getPayrollSettings`); otherwise it is shown as text and not sent.
- 2026-12-20, HR-1 stage 5: the error params are mapped in the area (`movementFailure`, a tested pure function): `PRL_MOVEMENT_DATE_INVALID` shows the allowed range as `DD/MM/YYYY`, `PRL_MOVEMENT_PERIOD_CLOSED` its reason, `PRL_HIRE_IDENTITY_TAKEN` the field, `PRL_EMPLOYER_IGSS_MISMATCH` the number to carry, and `AUTH_FORBIDDEN` with `NOT_RECORDER` its own text; the generic `core.errors.*` texts carry no interpolation.
- 2026-12-20, HR-1 stage 5: the tone map of the movement statuses (`MOVEMENT_TONE`: Borrador neutral, Registrada warning, Autorizada success, Retirada danger, Descartada neutral) and the file's two new statuses (`ALTA_REGISTRADA` warning, `ALTA_RETIRADA` neutral) are in `components.md`'s status tone table; the three menu ids are in `e2e/auth.sign-in.spec.ts`' `built` list and `rail.spec.ts` / `e2e/menu.rail.spec.ts` now expect "Control de personal" alone as "Próximamente" in the "Proceso" submenu (data only).
- 2026-12-20, HR-1 stage 5 (e2e, written, not run by the builder): `payroll.movements.spec.ts` works in December 2026 (Q1 for the Alta specs, Q2 for the approval, MES for the Baja and suspension specs) and puts back what it made (withdraws registered movements, discards drafts, `retire`). The approval spec leaves an `ACTIVO` file (an authorised Alta cannot be undone) and, when the settings hold no employer IGSS number, writes a synthetic one permanently; the run is voided. `support/payroll.ts` `retire()` still does not end a file with a Baja.
- 2026-12-20, HR-1 review, makers (BR-PRL-053, RECONCILE contract 1): `NoPersonnelControl` is replaced by `MovementPersonnelControl` (same file; HR-2 extends it with the roster and the declarations): `makers` answers the `recorded_by` of every movement of the run's period and frequency in `REGISTRADA` or `AUTORIZADA`, source `MOVEMENT`; a `RETIRADA` or discarded movement takes no effect, so its recorder is no maker (TC-PRL-022-61). `roster` still throws, `requireConfirmed` still passes. The approval bar on a maker is the engine's (the makers are noted as editors of the round: `APR_SEGREGATION_OF_DUTIES`, `role` `EDITOR`, as TC-PRL-048-08); `PRL_MAKER_NOT_INDEPENDENT` is payroll's own code for the return of an approved run and the answer and release of a held case, which already read the makers (TC-PRL-022-62 needed no new bar). A person who is both the preparer and a movement's recorder now reads as `MOVEMENT` (alphabetical first) in `makersOf`, so a return by him names that source; he is barred either way.
- 2026-12-20, HR-1 review, a leaver's pay (V338:Q10, BR-PRL-074, UC-PRL-017 A2): `PayrollRunComputation.files()` with `cutByBaja` (the ordinary run's preparation and recomputation and the advance, never a benefit run) takes as a file's termination date the earlier of its own and the date of a `REGISTRADA` or `AUTORIZADA` Baja dated inside the run's period (`LEAST(f.termination_date, b.on_date)`, one lateral join, read by the date and not by the movement's period: a `MENSUAL_ANTICIPO` Baja of the first half sits on the `Q1` period and must cut the month's settlement too). The pay of a `SALARIO_FIJO` and a guard's salary stop there (`paidDays`), a guard's attendance after it is dropped (absences, relief, overtime), a file whose date falls before the period's start is not selected, an advance is not paid to a Baja before the 15th; a withdrawn Baja changes nothing. The benefit runs are deliberately not cut (the finiquito covers a leaver's benefits and a benefit run in the Baja's own period would otherwise be prorated to a movement that may still be withdrawn). Tests TC-PRL-017-30, 31, 32. **OPEN, NOT BUILT, NEEDS A DECISION: a Baja recorded, corrected or withdrawn after the run was prepared (the movement window allows it while the run is `BORRADOR`) reaches the run's lines only when the preparer recomputes; nothing refuses a submission of a run computed before the movement, so the leaver is paid the whole fortnight and the approval then ends his file (TC-PRL-022-55..58 prepare, then record, then submit without recomputing). `run.stale` keys only on the period's validation stamp (`requireStamp`: `validated_by`, `validated_at`), not on movements. Sized option: a submit-time check for `ORDINARIA` and `ANTICIPO` runs, a Baja of the period dated inside it and created or updated after the run's last computation (`payroll_run.updated_at`, which a recompute moves while `BORRADOR`) answers `409` with a new code `PRL_RUN_MOVEMENTS_CHANGED` ("recompute first"; ERROR_CODES.md, UC-PRL-021 E-flow, one `MovementStore` query, about 30 lines plus a recompute step in the four tests above and a test that moves the clock, which the api tests pin).**
- 2026-12-20, HR-1 review, the readers of a registered, unauthorised Baja (file `ACTIVO`, no `termination_date`), one line each. Outside payroll no module reads `payroll_employee`'s status or `termination_date`: `partners` (CustomerContracts), `sales` (billing), `reporting` (Pending), `purchasing`, `treasury`, `association`, `assets`, `integrations` see payroll only through `VerifiedHours`, `AttendanceHolds`, `SalaryAdvanceWindow`, `SalaryAdvances` and the pending counts. Inside payroll:
  - run preparation and recomputation (`PayrollRunComputation.files`): cut at the Baja's date (above), right.
  - advance (`PayrollRunComputation.advance`): not paid to a Baja before the 15th, right.
  - benefit runs (`PayrollRunComputation.benefit`): the file's own `termination_date` (null until the approval), so a leaver's aguinaldo or Bono 14 is computed as an active employee's until the file ends: right (the finiquito covers benefits).
  - attendance import (`AttendanceService.takesAttendance`): a guard's rows past the Baja's date are still accepted, and the run no longer pays them: left as is.
  - attendance vacation summary (`AttendanceService` ~L645..653, `VacationDays.available`): accrues as for an active file until the approval: right.
  - the period's close check (`PayrollPeriodChecks`): the person counts as employed, so the month needs its run: right.
  - salary-advance window (`JdbcSalaryAdvanceWindow`): answers `PENDING_MOVEMENT` for a `REGISTRADA` movement (HR-1 stage 4): right.
  - labour file reads, payslips and registers (`LabourFileService`, `PayrollReportService`): `ACTIVO`, no date until the approval: right (BR-PRL-019).
  - insight reports and the finiquito list (`PayrollInsightReports`, `SettlementService` filters): `ACTIVO` until the approval: right.
  - finiquito draft (`SettlementService`, UC-PRL-036..038): allowed for an `ACTIVO` file, the last day is typed: right, as it covers the benefits only.
  - benefit accounts, openings and applications (`prl/benefit`): read the file's status for their own refusals only and never act on `BAJA`: unchanged.
  - pay change, staff document, file change, loan and post assignment (`PayChangeService`, `StaffDocumentService`, `FileChangeService`, `PayLoanService`, `PostAssignments`): still accepted for an `ACTIVO` file with a registered Baja (V338 does not bar it either): left, provisional.
  - billing (`JdbcVerifiedHours`, read by `sales`): still counts a guard's validated hours past the Baja's date, which the run no longer pays: left (the customer is billed for service rendered; a guard's replacement is the operations' matter).
  No change made to any reader but the run's.
- 2026-12-20, HR-1 review, the movement's update (`MovementStore.update`) is conditional on the status and the version read as well as the lock, and a miss answers `PRL_MOVEMENT_STATUS_INVALID` (with the status now stored) instead of an `IllegalStateException`; the lock order (file, then movement `FOR UPDATE`) already serialises the authorisation, a withdrawal and a correction, so TC-PRL-022-63 tests the stale read through the store (a version miss; a row whose status moved with its version unchanged cannot be written without the owner's guard off).
- 2026-12-20, HR-1 review, the proof's swap window (`payroll-suspension-proof`): NOT done, **wave-end**. The ASOC pagaré's fix (`track/asoc-v338-s4`, commit `eea06a9a`) is association's own (`PromissoryHasher` streams the stored object through its presigned link, then `FileStorage.put` stores a server-owned copy; the confirm becomes three steps with no transaction held across the copy), not a platform helper, and it is not merged here; following it for the proof would restructure both `SuspensionService.record` and `.correct` (attach, copy, release) and duplicate the helper, well past 100 lines. At the wave's end, with S4 merged, lift the copy into `platform.api.files` (the link read, the copy with the size cap, the release of the upload) and use it for both purposes; until then the proof's 15-minute presigned link can swap the object after the server read its first bytes (the type check), the movement keeps a client-writable object, and its bytes are not what the type check saw.
- 2026-12-20, HR-1 review, the audit of the removed UC-PRL-009 path: no caller remains in `scripts/demo-data.py`, `db/seeds`, `docs/demo`, `web/e2e` or `web/projects` (the seeds write no `BAJA` file; `170` and `180` read `termination_date` only to bound a guard's days); `web/e2e/payroll.runs.spec.ts`' header still says the run's employee file "is terminated" (stale comment: `retire` ends no file since HR-1; frozen e2e text left to the next edit of that spec).
- 2026-12-20, HR-1 review, STOPGAP (coordinator's decision; retired by HR-2's "Control de personal" gate): a registered Baja cuts a leaver's pay when a run is prepared or recomputed, but a movement recorded, corrected or withdrawn after that left the run stale and the leaver was paid the whole fortnight. The submission (UC-PRL-021 E7) and the approval (UC-PRL-022 E11) of an `ORDINARIA` run or an `ANTICIPO` refuse `409 PRL_RUN_MOVEMENTS_CHANGED` (`params.movements`, their numbers, at most 10) when a `REGISTRADA` or `RETIRADA` movement of the run's period and frequency has `updated_at` later than the run's `computed_at` (a draft takes no effect; an `AUTORIZADA` one was settled by an approval; every change of a movement goes through `MovementStore.update`, which sets `updated_at` from the clock). The new column `payroll_run.computed_at` (`V20261219060600__prl_run_computed_at`, nullable, no backfill: read as `created_at` when null) is set by the preparation and each recomputation, because the run's own `updated_at` moves with each review and approval step. The review step (UC-PRL-048) is not checked: the check stands at the two steps where a run commits to its figures (the submission and the final approval), and the approval's check runs before its own authorisation. Aguinaldo, bono 14 and complementary runs read no movement and are not checked. A recomputation clears the condition; a run in `EN_REVISION`/`VALIDADA` is returned (UC-PRL-023) first. TC-PRL-021-11..15, 022-64 (the approval check is reachable only by a change that skips the API's period window, since a movement is recorded, corrected or withdrawn only while the fortnight's run is a draft, so its test writes the change as the owner: a defence behind the submission's check); TC-PRL-022-55..58 and the tests that prepared a run and then recorded a Baja now recompute before submitting.
- 2026-12-20, HR-1 review, the stale-run check also sees a movement corrected OUT of the fortnight (security review of the stopgap): the first query read the movements now in the run's period and frequency, so a Baja moved to the next fortnight (or an Alta to another frequency) after the computation left the old run's cut wrong. `MovementStore.changedSince` also reads the kept revisions (`payroll_request_revision`, kind `MOVEMENT`) whose snapshot `periodId` and `frequency` are the run's and whose `recorded_at` is later than `computed_at`; each movement is counted once. The Alta's, the Baja's and the suspension's corrections all write `periodId` and `frequency` in the snapshot, so no writer changes. TC-PRL-021-14, 021-15. Still a stopgap, retired by HR-2's "Control de personal" gate.
- 2026-12-20, HR-1 review, no deadlock between the stopgap and a transfer Alta (advisor's item 1): a recomputation puts a registered Alta into the run's snapshot, and the submission then demands verified bank details (BR-PRL-051, UC-PRL-021 E6). A holder of `employee.verify` other than whoever set the details verifies them at any time through the employee's own endpoint (`POST /api/v1/employees/{id}/verify-bank`, UC-SUP-014, BR-SUP-023), so the run is submittable: record the Alta, a second user verifies, recompute, submit, approve. TC-PRL-100-17 now walks that real path (the owner-SQL `computed_at` workaround is removed); the approval's own verification (`mayVerify`) is still covered by TC-PRL-022-60 through the seam. No rule changed.
- 2026-12-20, HR-1 review, the stale-run check's race (advisor's item 2): a movement write and a run's create or recompute exclude each other. Every movement write (record, correct, withdraw, complete a draft) takes the period `FOR SHARE` in `MovementWindow.resolve` or `requireOpen` before it reads the clock for `updated_at` (the Baja's `now` at insert, `MovementStore.update`, the withdrawal's `withdrawn_at`), and the run's create (`periods.stored(lock = true)`) and recompute (`lockRun`) hold the period `FOR NO KEY UPDATE` and read `computed_at` after it. A write that committed first is read by the computation and has the earlier instant; one that waits gets the later instant and trips the check. No code moved, comments added in `create` and `recompute`, one clause in the payroll lock-order bullet of `backend/CLAUDE.md`; TC-PRL-020-04 holds the period `FOR SHARE` on a second connection and shows the recomputation waits for its commit.
- 2026-12-20, HR-2 stage 1: a kind's list is the control's period and frequency's movements `REGISTRADA`/`AUTORIZADA` only; "en expediente" files are not part of it. Drafts have no period: a Baja or suspension draft is scoped by its file's frequency, an Alta draft by `draft_data.frequency` (absent concerns every frequency).
- 2026-12-20, HR-2 stage 1: the roster mirrors `PayrollRunComputation.files()` with the floor at the period's start, not the window's, so a first-half leaver stays in a `MENSUAL_ANTICIPO` month roster (RECONCILE contract 9); `SUSPENSION_VIGENTE` is read from the movements by date; a `TURNOS` file is never excluded; `absenceAdjustmentCents` is 0 until stage 2.
- 2026-12-20, HR-2 stage 1: GET needs `payroll.read` only (`@RequiresPermission` takes one code); PUT and POST carry `frequency` in the body; a run past `BORRADOR` reuses `PRL_MOVEMENT_PERIOD_CLOSED` (`RUN_PAST_DRAFT`); a pair period/frequency that does not fit is `QUERY_PARAM_INVALID` on GET and `VALIDATION_FAILED` (`NOT_ALLOWED_VALUE`) on the body.
- 2026-12-20, HR-2 stage 1: fingerprints are computed, never stored (SHA-256 hex; movement status and times never enter, so the run's authorisation does not flip an answer); a withdrawn movement can therefore make an older answer CURRENT again. A repeat of the current answer, and a re-confirmation of the same roster, write nothing; a confirmation is replaced, never withdrawn.
- 2026-12-20, HR-2 stage 1: makers are the movements' recorders plus the latest declarant of each kind and the confirmer (a superseded declarant is none, as a withdrawn movement's recorder is none in HR-1). The view carries no names, cost centres or salaries; the web reads them from the files. The gate's order is DECLARATION_MISSING, DECLARATION_STALE, HR_PENDING, NOT_CONFIRMED, ROSTER_CHANGED; on a confirmation `seen` is compared first.
- 2026-12-20, HR-2 stage 1: the migration's declaration guard named a variable `found`, which shadows PL/pgSQL's `FOUND` (caught by the tests; now `matched`). The database tests (TC-PRL-109-10) sit in `PersonnelControlApiTest`, not a separate guards class.
- 2026-12-20, HR-2 stage 3 (web): one page (`ControlPage`, `/nomina/personal/control`, declared before `personal/:kind`; menu id `payroll-staff-control`, `payroll.read` or `payroll.employee`, removed from the rail's `COMING_SOON`). The period and frequency are in the URL (`?periodo=&frecuencia=`); the frequencies offered follow the period's kind (`Q1` QUINCENAL or MENSUAL_ANTICIPO, `Q2` QUINCENAL, `MES` MENSUAL or MENSUAL_ANTICIPO, UC-PRL-109 E2) and the first is the default. `seen` is the fingerprint the page read; `PRL_CONTROL_CHANGED` and every other refusal reload the control, and the refusal is shown in a banner until the next action (`PRL_DECLARATION_INVALID` and `PRL_PERSONNEL_NOT_CONFIRMED` by their `params.reason`, the kinds translated).
- 2026-12-20, HR-2 stage 3: the answer carries ids and codes only, so the page reads the included staff's names and salaries from the labour files (all pages of `listLabourFiles` of the frequency, once) and their cost centre one `getLabourFile` per row on view (25 a page, by code, plus the dimension catalogue). Backend gap, not blocking: names, cost centre and salary on `roster.included`, and `declaredByName`/`confirmedByName`, would save those calls; until then an author who is not the signed-in user and whom the profile cannot read (`user.read`) shows as "Otra persona". V338's "Anticipo pagado" column is not built (no field).
- 2026-12-20, HR-2 stage 3 (e2e, written, not run by the builder): `payroll.control.spec.ts` works in June, July, August and October 2026 (`MES`, `MENSUAL`); a confirmed control cannot be undone and its declarations stay, so TC-PRL-111-12 and -11 share October (the refusal first, with a Baja draft discarded in `finally`). The specs record and settle their own Bajas and drafts.
- 2026-12-20, HR-2 stage 2a, the schema: `roster_fingerprint` is added (`V20261219061200__prl_run_roster_fingerprint`); HR-1's `computed_at` stays (advisor review, 2026-12-20: RUN-3's `PRL_RUN_ENTRIES_CHANGED` reads it) and is still written by the preparation, each recomputation and the save of an advance's cut, with the clock read after the period lock; no HR-2 check reads it, the fingerprint does. A trigger lets the fingerprint change only while the run is `BORRADOR`; benefit runs keep none.
- 2026-12-20, HR-2 stage 2a, gate order and reach: the roster is read once by the computation and its fingerprint stored (no second read); `requireRoster` reads it again at the submission, review and approval (a double read, accepted). Held-case recomputes (`computation.ordinary(..., onlyFile, ...)`) read the roster but have no gate of their own.
- 2026-12-20, HR-2 stage 2a, what the gate can refuse where: a control cannot be declared or confirmed again once a run of the fortnight is past `BORRADOR`, so `DECLARATION_MISSING` and `NOT_CONFIRMED` can only stand at the preparation (and at a recomputation of a draft); at the submission, review and approval only `DECLARATION_STALE`, `HR_PENDING` and `ROSTER_CHANGED` can, from changes the API no longer takes (owner-written in the tests). A refused review or approval is cleared by the return (UC-PRL-023), the confirmation again and the recomputation.
- 2026-12-20, HR-2 stage 2a, a decided staff document changes the fingerprint (its status is part of it): a run computed with a document pending must be recomputed, on a control confirmed again, after the document is decided (TC-PRL-021-04).
- 2026-12-20, HR-2 stage 2a, the guard under a suspension: his attendance is cut to the days outside the suspension's own span (`from` to `to`), not "on or after its start": the days after its end are worked. A guard is never excluded; a TURNOS file takes no adjustment and its `AUSENCIA_SIN_GOCE` documents keep the days path.
- 2026-12-20, HR-2 stage 2a, the adjustment: per `SALARIO_FIJO` file, each live `REGISTRADA`/`AUTORIZADA` suspension and each approved `AUSENCIA_SIN_GOCE` with a non-null `salary_adjustment` contributes `mulDiv(adjustment, insideDays, totalDays)` (one half-up rounding each), summed; the `AUSENCIA` line is `min(salary x days / 30 + adjustment, base pay)`, its quantity the days. A null adjustment on a document means the days path (BR-PRL-005); a typed 0 means adjusted with no deduction. Provisional on Open conflict #48.
- 2026-12-20, HR-2 stage 2a, an advance-netted file the roster leaves out (`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE`) stays in the settlement with its own dates and no adjustment, so the advance paid is netted (TC-PRL-017-41).
- 2026-12-20, HR-2 stage 2a, `PayrollLotService.makersOf` takes `PREPARER` when a user holds it among several maker sources, so the preparer who also declares keeps the old `APR_SEGREGATION_OF_DUTIES` refusal instead of `PRL_MAKER_NOT_INDEPENDENT` with source `DECLARATION`.
- 2026-12-20, HR-2 advisor review: a run past its draft whose `roster_fingerprint` is null (an `ORDINARIA` or `ANTICIPO` computed before the gate; no migration touches it) is refused at the submission, review and approval as `PRL_PERSONNEL_NOT_CONFIRMED` `ROSTER_CHANGED`; the way out is a return, a confirmed control and a recomputation (TC-PRL-022-69). The fingerprint's coverage of a Baja corrected or moved, a suspension's span and adjustment is proven by TC-PRL-021-14, 20, 21, 22. The control's declarant and confirmer are makers (`DECLARATION`): barred from the approval (`APR_SEGREGATION_OF_DUTIES`, the engine's step) and, once approved, from returning it or releasing a held case (`PRL_MAKER_NOT_INDEPENDENT`) (TC-PRL-022-67, 68, TC-PRL-083-06).
- 2026-12-20, HR-2 advisor review, the adjustment's days: the days of a suspension or document inside the period are clipped to the file's paid days (from the later of the period's start and the hire to the earlier of the period's end and the projected termination), so a Baja and a suspension never cut the same day twice (TC-PRL-017-42). The labour reviewer's question "Conflict 48" is in `pending.md`.
- 2026-12-20, HR-2b (coordinator's decision, BR-PRL-075 Draft): the drop for `SUSPENSION_VIGENTE` is for a person who is not leaving; a `SALARIO_FIJO` file with a Baja in the fortnight and a suspension in force on the cut-off stays on the roster as a leaver paid to min(Baja, the day before the suspension begins), kept as `projectedTerminationDate`; with no day to pay (suspension from before the period or hire, or on the period's first day) it stays dropped (`PersonnelRosterReader.leaverOf`; TC-PRL-017-43, TC-PRL-109-13).
- 2026-12-20, HR-2c: a guard (`TURNOS`) who leaves by a Baja of the fortnight with a suspension in force on the cut-off is paid, like the `SALARIO_FIJO` leaver, to min(Baja, the day before the suspension begins) and his attendance after it counts for nothing (`PersonnelRosterReader.leaverOf` no longer reads the scheme; with no day to pay he is excluded `SUSPENSION_VIGENTE`; TC-PRL-017-44); before this he was paid base salary to the Baja whatever the suspension. A guard who does not leave keeps full base pay and loses only the attendance inside the span (TC-PRL-017-39; part of Conflict 48). A suspension's start corrected moves the pay end and the fingerprint (TC-PRL-021-23). The advance: a Baja before the cut-off takes the file out of the cut (TC-PRL-081-10, 13), so there is no ceiling to bound for it; the settlement keeps the leaver (BR-PRL-075) and nets no advance; a leaver whose Baja falls in the second half after the advance was paid is netted whole when the days before the suspension cover it (TC-PRL-081-14). Gap, not built: the advance's ceiling for a Baja in the second half ignores it (the first-half roster does not read it).
- 2026-12-20, HR-2d (the user's decision V338:Q7-SUSP, "pay worked days"; BR-PRL-075): `PersonnelRosterReader.paidTo` (was `leaverOf`) applies to every file: a suspension in force on the cut-off gives a pay end = min(Baja if any, the day before the suspension begins); none left to pay: `SUSPENSION_VIGENTE`. The roster entry gets a new field `payEndDate` (additive in the control's JSON and in `openapi.json`); `projectedTerminationDate` is back to the Baja's date only (a person leaving), because the web shows it as "Baja el" and a non-leaver is not terminated. The run reads `payEndDate` for pay, attendance and the advance's earned figures, and `projectedTerminationDate` for who is in an advance (a Baja before the cut-off keeps a file out). The fingerprint's file line covers both (`F|id|hire|projected|payEnd|salary|I/X|reason`). No code path writes a termination date for a non-leaver (only a Baja's authorisation does, `LabourFileService`).
- 2026-12-20, HR-2d, a guard's suspended days: each day of his suspension spans inside the days he is paid is an absence day at salary / 30, added to `AUSENCIA_DIAS` (the sum rounded once, capped at the base pay), because BR-PRL-073 says he is paid his validated attendance and the typed adjustment is the `SALARIO_FIJO` path; his attendance rows in a span stay dropped, so no day counts twice (TC-PRL-017-39, 44, 45). Web: the control page still shows only "Baja el"; showing `payEndDate` is left to a later stage.
- 2026-12-20, HR-2d, the advance: a file suspended on the 15th stays in the cut with its earned figures to the pay end (TC-PRL-081-15); the settlement pays the same days and nets the advance; TC-PRL-081-14 is unchanged (its suspension is registered after the advance was paid).
- 2026-12-20, HR-2 advisor review, the adjustment's days: the days of a suspension or document inside the period are clipped to the file's paid days (from the later of the period's start and the hire to the earlier of the period's end and the projected termination), so a Baja and a suspension never cut the same day twice (TC-PRL-017-42). The drop for `SUSPENSION_VIGENTE` stays literal (a suspension in force on the cut-off, whatever the Baja); the labour reviewer's question "Conflict 48" is in `pending.md`.

- 2026-12-20, HR-4 docs (UC-PRL-124..126, BR-PRL-080, 081, PRL_ANNEX_CHANGED): the premise "a `RETIRAR_ALTA` case decided between the submission and the approval" does not occur: a case is only marked while the run is `VALIDADA` (UC-PRL-075, which moves no movement); `answer` and `release` need `APROBADA`, and the release is what withdraws the Alta, after the last comparison. So the annex survives held cases as `requireRoster` does: compared at the review and the approval only, the frozen row never rewritten, the release adds no row and no check (TC-PRL-126-13). No check is invented at the release.
- 2026-12-20, HR-4 docs: "File En expediente" is V338's synthetic record (L35633), not a file status: a file of the frequency (`ACTIVO` or `BAJA`) whose hire or termination date is in the control's window and that has no `REGISTRADA`/`AUTORIZADA` movement of that kind. `ALTA_REGISTRADA` files already have their movement as a record, so they would be listed twice; `ALTA_RETIRADA` ones are out. Never a suspension. It has no number, recorder or revision and adds no maker.
- 2026-12-20, HR-4 docs: the fingerprint is the SHA-256 of canonical lines over the annex JSON alone (`ANNEX1`, `D`, `R`, `C` lines, UC-PRL-126): no movement or file status, no time, no declaration `at`, no user name. Names (given names, surnames, the partner's name) and the position ARE in it (the brief lists them; V338's `sameRows` compares everything); consequence: an `IDENTIDAD` or `CONTRATO` file change authorised (also from the board) after the submission makes the next review or approval answer `PRL_ANNEX_CHANGED` (TC-PRL-126-10, TC-PRL-125-14), the way out being the return and a resubmission. Provisional: the owner may prefer to leave names and position out.
- 2026-12-20, HR-4 docs: the pay changes of the annex are the approved ones dated within the run period's start and end on files of the run's frequency, loans excluded; `before` is the stored `previous_amount` (stable). `PayrollLotService.recordMakers` selects by the run's lines instead; the difference is stated in UC-PRL-126 (the annex shows a proposer who is no maker when his file is not in the run). The annex adds nothing to `PersonnelControl.makers`: the pay changes' proposers are already makers (`PAY_CHANGE`) and the deciders must not be.
- 2026-12-20, HR-4 docs: the seam `PersonnelAnnexes` keeps both signatures (RECONCILE contract 1): `freeze(runId)` is called right after the submission's status update and reads the submitter from `submitted_by`; the benefit-kind no-op lives inside the implementation; the calls follow `requireRoster` (roster first). `NoPersonnelAnnexes` is removed.
- 2026-12-20, HR-4 docs: a run past its draft with no annex row is `PRL_ANNEX_CHANGED` with `params.reason` `NO_ANNEX` (as TC-PRL-022-69 did for the roster); the return never reads the annex. The test erases the row with the append-only trigger disabled for that statement.
- 2026-12-20, HR-4 docs: all the annex's test cases are `TC-PRL-126-NN` (RECONCILE's blocks on UC-PRL-021, 022 and 048 are already used up and a new `api` row on a built use case would need a test before the code exists); UC-PRL-021, 022 and 048 cite them in prose.
- 2026-12-20, HR-4 docs: the board's batch (UC-PRL-125) locks every request first, sorted by type and id, then lets each service lock its own; validates every note (BR-PRL-079) itself because the checks live in the controllers; a staff document has no `CERRAR` and takes no note on `AUTORIZAR` (`NOT_ALLOWED_VALUE`); `salary` only for the `AUTORIZAR` of a `SUELDO` change; 1 to 100 items; `Idempotency-Key` required; answer `200` with the decided items. No `REQUIRES_NEW` is on the path (the only one is `TenantTransactionRunner`, for jobs and sign-in); the batch must never catch a service's exception and go on.
- 2026-12-20, HR-4 docs: the board (UC-PRL-124) is an offset list, oldest first, `total` allowed, each row embedding the request exactly as its own list returns it (`review`) plus `own`, `decidable` and `salaryTypedBack`; permission `payroll_change.approve` alone. The new migration, `PayrollExportPart`'s claim, `PrlCodes.PRL_ANNEX_CHANGED` (409) and the OpenAPI snapshot are for the builders.
- 2026-12-20, HR-4 docs (advisor review): BR-PRL-080 and 081 cite V338:Q6 (V338 wins outside the invariants) and are plain `Draft (provisional: V338:Q6)`, not labour items: the annex and the board carry no labour-law figure. The batch's lock order is requests, then the documents' periods `FOR SHARE`, then the items' files `FOR UPDATE`, then their partners, each in id order, because locking requests alone does not stop two batches on disjoint requests and shared files from crossing, nor a batch from crossing a run's approval (TC-PRL-125-11). Only the `DEVOLVER` and `CERRAR` notes get BR-PRL-079's check (an approval comment keeps the single call's length check); the answer carries `effectiveFrom` and `bankVerified` as the single calls do.
- 2026-12-20, HR-4 docs: for the code builder: `PRL_ANNEX_CHANGED` (409) is in `ERROR_CODES.md` and `es.json` already, so the registry test fails until `PrlCodes.kt` gets it; the web's audit labels need `payroll_run.annex_freeze`; `payroll_run_annex` needs its claim in `PayrollExportPart`; `params.reason` (`CHANGED`, `NO_ANNEX`) and `params.employees` are this slice's own design; BR-PRL-053's statement carries a HR-4 sentence (the annex adds no maker), which the plan did not ask for.
- 2026-12-20, HR-4 stage 1 (the annex, backend): `V20261219061800__prl_run_annex`; audit action `payroll_run.annex_freeze` with entity type `payroll_run_annex` (added to `PayrollEventLog.ENTITY_TYPES`), the row's id as entity id. The table's guard also proves the folio (the run's number, `-R`, the submission) and takes the run `FOR NO KEY UPDATE` (the run's services hold it already); `annex` is bounded by `pg_column_size <= 8 MiB` (compressed size, a loose bound). The seam is one class `PersonnelAnnexService` (freeze, requireUnchanged, the read); the benefit-kind no-op is inside it; each call in `PayrollRunService` is one line, `requireUnchanged` right after `requireRoster` in review and approval.
- 2026-12-20, HR-4 stage 1, the annex's composition where the UC left room: records sort by kind, code, origin as text (`FILE` before `MOVEMENT`), then the movement's or the file's id; `declarations` carry the latest answer of the kind even when it is stale; `adjustment` is read for suspension records only (null for the others); `salary` skips `CASO` rows as the roster does, `extraBonus` is the `BONO_EXTRA` concept in force on the period's end; the partner's `name` is read through `partners.api.Employees.byIds` (no lock); a file hired and terminated inside the window gives two `FILE` records. Every kind of pay change but `PRESTAMO` is listed (`CUOTA_ASOCIACION` included).
- 2026-12-20, HR-4 stage 1, `PRL_ANNEX_CHANGED.params.employees`: the codes (sorted, at most 10) of the employees whose `R` or `C` lines differ between the frozen annex and the rebuilt one, either side; empty for `NO_ANNEX` and when only a declaration differs.
- 2026-12-20, HR-4 stage 1, tests: TC-PRL-126-01..12, 14..16 are in `PersonnelAnnexApiTest` (fixture: SALARIO_FIJO files on the second fortnight of November, a cheque unless a test needs a verified transfer); TC-PRL-126-13 is in `PayrollRunApiTest` (the held-case helpers are private there). Not tested: the recall of an advance and its resubmission (TC-PRL-126-07's last clause, UC-PRL-083) and a `COMPLEMENTARIA` run beside the `AGUINALDO` one (TC-PRL-126-08; the guard's refusal of that kind is TC-PRL-126-16).
- 2026-12-20, HR-4 stage 2 (the board, backend): code in `payroll.prl.decisions`; no new error code, no migration. `GET /decisions` reads each kind through its own service's `list` (every page of `PENDIENTE`), merges, sorts (the caller's keys, then `type`, then the id as text) and pages in memory, so `total` is exact; the three lists' indexes were not checked and none added (UC-PRL-124 "Counts" is left to the db-reviewer; the pending set is small).
- 2026-12-20, HR-4 stage 2: `POST /decisions` shape (stage 1) and the BR-PRL-079 notes are checked in the controller before `Idempotency.run`, as the single endpoints do; a body with shape errors answers them even when the key is missing. An empty `items` is `REQUIRED` on `items`; a refused note is the lowest request index; shape errors come before notes. The items are applied in the order of type then id compared as text (the database's uuid order, not `java.util.UUID.compareTo`).
- 2026-12-20, HR-4 stage 2: stage 2's lock statements read the pay change's kind, the files and the documents' spans in the same statements, so stage 3 (the salary `REQUIRED` or `NOT_ALLOWED_VALUE` by the row's kind, all items at once) needs no extra read; every item's labour file is locked `FOR UPDATE`, a staff document's included (the UC says every item's employee), and the partners through `Employees.lockAll`.
- 2026-12-20, HR-4 stage 2: the "no `REQUIRES_NEW`" proof is a source scan (comments stripped) of the three services, `LabourFileService`, the decisions package, `approval`, `audit`, `numbering` and `partners.emp`, run inside TC-PRL-125-03's test (the UC lists no TC of its own for it). TC-PRL-125-11's last scenario (a batch against a run's approval) is not built: it needs a run reviewed and approved while a batch runs.
- 2026-12-20, HR-4 stage 2: the UC-PRL-125 sample shows a file change at version 3 after a return; a returned request moves by one version, so the test reads 2 (the sample is illustrative). The board's `review` is typed `oneOf` the three responses in the OpenAPI schema.
- 2026-12-20, HR-4 stage 3 (web, the board): the board is a section of "Autorizaciones" (`bba-decision-board`) for a holder of `payroll_change.approve`; the older per-item trays of pay changes and documents stay under it, so a pending request appears in both until the trays are retired (their e2e specs in `payroll.files.spec.ts` read them). The API sends only `proposedBy`'s id, so the column says "Usted" for the caller's own and "Otra persona" for the rest. The employee filter is the labour file's id. Filters, sort and page are kept in the component, not in the URL.
- 2026-12-20, HR-4 stage 3 (web, the batch): a refusal that says the board is out of date (`VERSION_CONFLICT`, the three status codes, `PRL_REQUEST_STALE`, `RESOURCE_NOT_FOUND`) drops the choice of the request it names and reads the board again; every other choice stays. A choice whose row has another version after a reload is dropped with a notice, and a choice whose row is gone is dropped when the whole board was read. The `Idempotency-Key` is kept for a retry of the same body and renewed when the body changes.
- 2026-12-20, HR-4 stage 3 (web, the annex): "Imprimir anexo" prints from the run page (the rest of the page is `no-print`), with no page of its own. `PRL_ANNEX_CHANGED` keeps a generic message in the core catalogue; the run page keeps the refusal as a notice that names the employees that differ (`params.employees`) and offers "Devolver a preparación".
- 2026-12-20, HR-1 stage 4: `PENDING_MOVEMENT` ignores the movement's effective date and the query `date` (T-PRL-HR L164 says only "has a `REGISTRADA` movement"): a registered movement holds the employee back until its run authorises or its recorder withdraws it. `pendingMovementFiles` reads the tenant's `REGISTRADA` movements in one query and intersects them with the file ids in Kotlin (no id list as parameters; a fortnight's registered movements are few); its unused `date` parameter is removed.
- 2026-12-20, HR-1 stage 4: TC-PAY-073-03 builds its `AUTORIZADA` movement with the movement guard off for that one statement (as `PersonnelControlApiTest.authorise`), and has no `HIRED_AFTER` case because a registered Baja cannot precede the hire inside its period.
- 2026-12-21, V338 wave end (user, Q4; `track/prl-sec-v338`): the proof's swap window (the 2026-12-20 HR-1 review entry above) is CLOSED. `SuspensionProofCopier` (before the movement's transaction, called by `MovementController`) attaches the upload, streams it through `SuspensionProofHasher` into a server file, re-checks its first bytes against the declared type (the bytes read now are not the bytes the store checked), stores it with `FileStorage.put` and hands the movement the copy; `finish` releases the upload and, unless a movement names it, the copy. Choices the plan did not settle: the upload is spent from the attach on, whatever the movement answers, so the web (`SuspensionDialog`) asks a fresh upload after any refusal; a refusal of the copy step is held and thrown where the attach was, so the body's validation errors still come first and an idempotent replay never reaches it; the SHA-256 is not stored (the movement has no hash column; the test compares the stored bytes' hash with the original's).
- 2026-12-21, V338 wave end (user, Q4): the employer IGSS number's `PUT` of UC-PRL-041 no longer changes or clears a held number (supersedes the 2026-12-20 entries above that left it): `VALIDATION_FAILED` with the field error `employerIgssNumber` `NOT_ALLOWED_VALUE`, `params.reason` `HELD` (no new error code); setting it while none is held stays allowed (the list: "set once, by the first authorised Alta or here while empty"); the body must carry the held number again, which the screen's dialog already did. No database guard: the HR-3 `IDENTIDAD` write and the `PUT` update the same column as the same role, so the table cannot tell them apart. TC-PRL-041-06 rewritten; `web/e2e/payroll.rules.spec.ts`'s restore sends the held number back.
- 2026-12-21, V338 wave end (user, Q17; `track/prl-exp-v338`): the Alta's file code is `EXP-YYYY-NNNNNN` (BR-NUM-002), from the `EXP` counter of the year of the request; the `payroll.employee-code` advisory lock was dropped because nothing else needed it (the counter serialises the codes; two Altas of one new CUI end in the partner's unique key, as `EmployeeService` already answers it). Codes typed by hand (UC-PRL-003, seeds `A-0001`, `G-0001`, the demo's `EM-D01..03`) stay free text 1 to 20 characters, a named exception like BR-INV-018, provisional; no CHECK existed for the generated code, so no migration. The readers (the attendance import, the IGSS and ISR reports' "Código") read no format. `rules/README.md`'s Open conflict #50 row still names `EM-NNNNNN`: left to the NUM track that owns BR-NUM-002.
