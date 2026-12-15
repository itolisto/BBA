# Error codes

The registry of every error code the API can return (see `CLAUDE.md`, "Errors are codes, not text"; response shape in `API_CONVENTIONS.md`, section 11). Codes are stable and never reused. The web keeps one translation per code; a code missing there is a bug in the web, not a reason to send text.

## Error codes

Layout (ADR-0013, "Shared files"): one heading per module prefix, one code per row, rows sorted by code. Add a row under its module's heading, in order; never reorder or reflow other rows. In code, each backend module declares its own enum, and a registry test compares the enums with this file.

Columns: Code, HTTP, Meaning, Params, Rule, Raised by.

### Generic (`platform`)

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `CSRF_TOKEN_INVALID` | 403 | Missing or wrong XSRF header, or bad `Origin` on a non-GET | none | | every non-GET (ADR-0006) |
| `CURSOR_INVALID` | 400 | Cursor is malformed, expired, or was issued for a different sort or filters | none | | cursor-mode lists |
| `FILE_NOT_UPLOADED` | 422 | A part of the upload is not in the store (never sent, or sent and refused by it) | `part` | ADR-0019 | file confirm calls (UC-INV-017) |
| `FILE_TOO_LARGE` | 422 | Uploaded file over the size declared or allowed | `max` (bytes), `part` | | file ask and confirm calls (UC-INV-016, UC-INV-017) |
| `FILE_TYPE_NOT_ALLOWED` | 422 | Uploaded file type not allowed for this use, or its bytes are not of the declared type | `allowed`, `part` | | file ask and confirm calls (UC-INV-016, UC-INV-017) |
| `FILE_UPLOAD_NOT_FOUND` | 422 | The `uploadId` is unknown, of another company, owner or person, expired, or already used | none | ADR-0019 | file confirm calls (UC-INV-017) |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | The first request with this `Idempotency-Key` is still running | none | | endpoints that take the header |
| `IDEMPOTENCY_KEY_REUSED` | 422 | Same `Idempotency-Key` with a different request | none | | endpoints that take the header |
| `INTERNAL_ERROR` | 500 | Unexpected failure; only the `traceId` identifies it | none | | every endpoint |
| `MALFORMED_REQUEST` | 400 | Body is not parseable JSON or has the wrong type at the top level | none | | every write |
| `METHOD_NOT_ALLOWED` | 405 | HTTP method not supported on this path | `allowed` | | every endpoint |
| `PAGE_SIZE_INVALID` | 400 | `size` is below 1 or above 200 | `max` | | every list endpoint |
| `PAYLOAD_TOO_LARGE` | 413 | Request body over the size limit | `max` (bytes) | | every write |
| `QUERY_PARAM_INVALID` | 400 | Unknown query parameter, or a value that does not parse | `param` | | every list endpoint and every report read (UC-FIN, UC-REP) |
| `RATE_LIMITED` | 429 | Too many requests; see `Retry-After` | `retryAfterSeconds` | | every endpoint |
| `RESOURCE_NOT_FOUND` | 404 | Id does not exist, or belongs to another tenant | none | ADR-0004 | every by-id endpoint |
| `SERVICE_UNAVAILABLE` | 503 | A dependency is down or the service is shedding load | none | | every endpoint |
| `SORT_FIELD_INVALID` | 400 | `sort` names a field outside the endpoint's whitelist | `field`, `allowed` | | every list endpoint |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `Content-Type` is not accepted | `allowed` | | every write |
| `VALIDATION_FAILED` | 400 | Request failed validation; details in `fieldErrors` | none | | every write |
| `VERSION_CONFLICT` | 412 | `If-Match` version is stale: the resource changed since the client read it | `current` | | every PATCH, DELETE and action |
| `VERSION_REQUIRED` | 428 | `If-Match` header missing | none | | every PATCH, DELETE and action |

### APR

The codes of the approval engine (ADR-0017), raised in the subject's use cases.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | The person submitted, edited or validated the round, so cannot take this step | `step` (`VALIDATE`, `APPROVE`, `REJECT`), `role` (`SUBMITTER`, `EDITOR`, `VALIDATOR`) | BR-APR-002; BR-PUR-002 for `REJECT` by the `VALIDATOR` of a purchase order; BR-PAY-017 for a supplier payment's preparer | UC-SUP-005..007, UC-INV-010, UC-INV-011, UC-PUR-006..008, UC-PAY-009, UC-PAY-011, UC-CLI-005..007, UC-AST-013, UC-AST-014, UC-REP-015, UC-REP-024, UC-PUR-028, UC-PUR-029 |

### AUD

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `AUD_EXPORT_TOO_LARGE` | 422 | More events match the export's filters than one file holds; narrow the dates or filter | `max` (the bound, `bba.audit.csv-max-events`) | BR-AUD-004 | UC-AUD-003 |
### AST

The codes of the fixed assets (slice 19a, the user's approved 19 list, 2026-12-07); the depreciation's codes since stage 4 (2026-12-08).

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `AST_ASSET_DEPRECIATED` | 409 | The asset has a live depreciation: its class, rate, start month, cost, acquisition date, opening amounts and business line do not change, it is not voided, nor is the supplier invoice that created it; its runs are voided first (UC-AST-009) | `code` (the asset's code), `fields` (the frozen fields sent, a change only), `year`, `month` (a sale dated before a later live depreciation, slice 19c) | BR-AST-006, BR-AST-013, BR-AST-017 | UC-AST-005, UC-PAY-004, UC-AST-013 |
| `AST_ASSET_DISPOSED` | 409 | An asset of the run or of the invoice is written off (`BAJA`, slice 19b stage 2) or sold (`VENDIDO`, slice 19c): its write-off or its sale is voided first (UC-AST-015, UC-SAL-004) | `code` (the asset's code, the first by code) | BR-AST-011, BR-AST-013, BR-AST-015 | UC-AST-009, UC-PAY-004 |
| `AST_ASSET_NOT_PENDING` | 409 | Only a `PENDIENTE` asset is completed | `status` | BR-AST-006 | UC-AST-004 |
| `AST_ASSET_STATUS_INVALID` | 409 | The asset's status does not allow the change: an `ANULADO` asset never changes again, a `PENDIENTE` one is completed instead (slice 19a stage 2); also an invoice asset's void, which only its invoice's void does (`origin` `FACTURA`); since slice 19b a movement is requested only for an `ACTIVO` asset, and since its stage 2 a `BAJA` asset never changes but by its write-off's void (a `VENDIDO` one, slice 19c, by its sale's void) | `status`, `origin` (an invoice asset's void), `assetId` (a sale's line, slice 19c) | BR-AST-008, BR-AST-013, BR-AST-015, BR-AST-016, BR-AST-017 | UC-AST-005, UC-AST-011, UC-AST-013 |
| `AST_CLASS_ACCOUNT_MISMATCH` | 422 | The class sent is not the one whose asset account is the asset's own (the invoice line's account set it) | `classId` (the asset's class) | BR-AST-007 | UC-AST-004 |
| `AST_DEPRECIATION_INCOMPLETE` | 409 | An open month up to the current one still waits for the asset's depreciation, so it does not leave yet (slice 19b stage 2; provisional, a-68); that month's run is generated first | `year`, `month` (the first such month) | BR-AST-018 | UC-AST-013 |
| `AST_DIMENSION_REQUIRED` | 422 | The class's expense account requires a dimension the asset does not carry, so its depreciation could not post | `dimension` (`BUSINESS_LINE`, `PROJECT`), `index` (the row, opening load only) | BR-AST-006, BR-AST-008, BR-JRN-013 | UC-AST-004, UC-AST-005, UC-AST-006 |
| `AST_EARLIER_MONTH_WAITING` | 409 | An earlier open month still has assets waiting for their depreciation; it is generated first | `year`, `month` (the oldest such month) | BR-AST-009 | UC-AST-007 |
| `AST_LATER_RUN_SKIPPED` | 409 | A depreciation run of a later month still open skipped the asset while it was written off or sold, so the write-off's or the sale's void would leave that month without its depreciation; that month's run is voided first, latest month first | `year`, `month` (the latest such month); `code` (the asset) on a write-off's void, `movement` (the disposal's movement) on a sale's | BR-AST-019 | UC-AST-015, UC-SAL-004 |
| `AST_MOVEMENT_PENDING` | 409 | A movement of the asset waits for its decision (slice 19b): another is not requested, the asset is not voided, nor is the supplier invoice that created it; the movement is approved or rejected first | `movementId`, `code` (the waiting movement's) | BR-AST-013, BR-AST-016 | UC-AST-011, UC-AST-005, UC-PAY-004 |
| `AST_MOVEMENT_STATUS_INVALID` | 409 | The movement is already decided (`APROBADO`, `RECHAZADO`, `ANULADO`, and `APLICADO`, a sale authorisation a sale has used, slice 19c); since slice 19b stage 2 also a void of a movement that is not an approved write-off, and (slice 19c) the cancellation of one that is not an approved sale authorisation (`CANCELADO` is final) | `status`, `kind` (a void or a cancellation) | BR-AST-015, BR-AST-016, BR-AST-017 | UC-AST-013, UC-AST-014, UC-AST-015, UC-AST-016 |
| `AST_NOTHING_TO_DEPRECIATE` | 409 | No asset waits for the month's depreciation: every `ACTIVO` asset depreciable in it has its live depreciation, or none is depreciable | none | BR-AST-002 | UC-AST-007 |
| `AST_RUN_NOT_LATEST` | 409 | An asset of the run has a live depreciation of a later month; that month's run is voided first | `year`, `month` (the later month) | BR-AST-011 | UC-AST-009 |
| `AST_RUN_STATUS_INVALID` | 409 | The run is already voided (`ANULADA`) | `status` | BR-AST-011 | UC-AST-009 |
| `AST_SALE_NOT_AUTHORIZED` | 409 | A sale invoice's asset line has no authorisation of its sale in force on the sale's date (approved, unused, the sale's date from the day of its approval to the last day of the next month, and still in force today: `reason` `NONE`), or its unit price is below the authorised minimum (`reason` `PRICE`); slice 19c | `assetId`, `code` (the asset's), `reason` (`NONE`, `PRICE`), `minimum` (cents, `PRICE` only) | BR-AST-017 | UC-SAL-003, UC-AST-011 |
| `AST_SYSTEM_ACCOUNT_MISSING` | 422 | A system role the posting needs names no account (slice 19b stage 2: `ASSET_WRITE_OFF`, a write-off with a book value above 0; slice 19c: `ASSET_SALE_COST`, a sale's disposal with a book value above 0); UC-COA-007 names it | `role` | BR-COA-007, BR-AST-015, BR-AST-017 | UC-AST-013, UC-SAL-003 |
| `AST_TRANSFER_SAME_LOCATION` | 422 | A transfer's destination is the branch and cost centre where the asset already is | none | BR-AST-014 | UC-AST-011 |

### AUTH

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `AUTH_ACCOUNT_LOCKED` | 429 | Sign-in from this network address is locked after repeated failures there, for any email; see `Retry-After` | `retryAfterSeconds` | BR-AUTH-003 | UC-AUTH-001 |
| `AUTH_COSIGN_LOCKED` | 429 | Co-signatures are stopped for a while for this requester: they have failed 5 in 15 minutes (in any company), or 3 naming the typed email; see `Retry-After`. Other requesters and sign-in are not affected | `retryAfterSeconds`, `scope` (`REQUESTER`, `PAIR`) | BR-AUTH-010 | UC-AUTH-015 |
| `AUTH_COSIGN_REFUSED` | 422 | A co-signature refused: unknown email, wrong password, no active accepted user in the company, or a profile without the purpose's code; never says which, and never 401 | none | BR-AUTH-010, BR-AUTH-004 | UC-AUTH-015 |
| `AUTH_COSIGN_SELF` | 422 | The email typed to co-sign is the requester's own | none | BR-AUTH-010, BR-APR-002 | UC-AUTH-015 |
| `AUTH_FORBIDDEN` | 403 | Authenticated but lacks the permission | `permission` | BR-APR-005 | every endpoint |
| `AUTH_INVALID_CREDENTIALS` | 401 | Sign-in refused: unknown email, wrong password, or no active user in the company (or in any company); never says which | none | BR-AUTH-004 | UC-AUTH-001 |
| `AUTH_LAST_USER_ADMIN` | 422 | The change would leave the company with no active, accepted user whose profile grants `user.update` | none | BR-AUTH-009 | UC-AUTH-008 |
| `AUTH_LINK_INVALID` | 400 | The link of an invitation or a reset does not work: unknown, of the other kind, used, replaced, expired, or its user deactivated or already accepted; never says which | none | BR-AUTH-007 | UC-AUTH-010, UC-AUTH-012 |
| `AUTH_OWN_USER_CHANGE` | 422 | A user tried to change their own profile or active flag | `field` | BR-AUTH-009 | UC-AUTH-008 |
| `AUTH_PASSWORD_INCORRECT` | 422 | The current password typed outside sign-in is wrong (counted against the address's password-check limit) | none | BR-AUTH-008 | UC-AUTH-010, UC-AUTH-013 |
| `AUTH_PASSWORD_REUSED` | 422 | The new password is one of the person's last passwords | `history` (how many are kept) | BR-AUTH-002 | UC-AUTH-012, UC-AUTH-013 |
| `AUTH_PERMISSION_NEEDS` | 422 | A code the profile would hold lacks the code it needs, or a code another still needs would be removed | `code`, `needs` | BR-AUTH-012 | UC-AUTH-017 |
| `AUTH_PERMISSION_NOT_HELD` | 403 | The editor grants a code they do not hold (a copy copies it, an edit adds it) | `code` | BR-AUTH-013 | UC-AUTH-016, UC-AUTH-017 |
| `AUTH_PERMISSION_UNKNOWN` | 422 | A code the backend does not declare | `code` | BR-AUTH-012 | UC-AUTH-017 |
| `AUTH_PROFILE_CODE_TAKEN` | 409 | The code of the new profile is already one of the company's | `code` | BR-AUTH-012 | UC-AUTH-016 |
| `AUTH_PROFILE_INACTIVE` | 422 | An inactive profile cannot be assigned, nor a user reactivated onto it | `profileId` | BR-AUTH-012 | UC-AUTH-007, UC-AUTH-008 |
| `AUTH_PROFILE_IN_USE` | 409 | The profile has active users: it cannot be deactivated | `userCount` | BR-AUTH-012 | UC-AUTH-018 |
| `AUTH_PROFILE_SEEDED` | 409 | A seeded profile never changes | none | BR-AUTH-012 | UC-AUTH-017..019 |
| `AUTH_SESSION_EXPIRED` | 401 | Refresh refused: 4 h idle or 8 h absolute limit reached, or the token family was revoked | none | ADR-0006 | UC-AUTH-002 |
| `AUTH_UNAUTHENTICATED` | 401 | No valid session | none | | every endpoint |
| `AUTH_USER_NOT_PENDING` | 409 | The invitation cannot be sent again: the person already accepted, or the user is inactive | `status` | BR-AUTH-007 | UC-AUTH-009 |

### BIL

The codes of batch billing (slice 21, module `sales`, package `sales.bil`, enum `BilErrorCode`), declared as 21a builds them (2026-12-11: UC-BIL-001..009, UC-BIL-011..013); slice 21b added `BIL_RATE_CHANGED`.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `BIL_BILL_EXISTS` | 409 | The contract already has a live pre-invoice (`BORRADOR`, `REVISADA` or `EMITIDA`) of the period | `bill` (its id) | BR-BIL-008, BR-BIL-013 | UC-BIL-001 (E4, the day's period emitted), UC-BIL-004 (E5, one contract asked) |
| `BIL_CONTRACT_NOT_BILLABLE` | 422 | The contract cannot be billed for the period | `reason` (`NO_FREQUENCY`, `NOT_IN_FORCE`, `NO_LINES`, `NO_RATE`, `CUSTOMER_NOT_ACTIVE`, `NO_CREDIT`, and since 21b `NO_BRANCH`, `VAT_CHANGED`), `contract` (its reference) | BR-BIL-005, BR-BIL-008, BR-BIL-010 | UC-BIL-004 (E4), UC-BIL-008 (E5), UC-BIL-010 (E5) |
| `BIL_EXTRA_BILLED` | 409 | The extra service is billed or cancelled already | `status` | BR-BIL-007 | UC-BIL-003 (E3) |
| `BIL_HOURS_ABOVE_VERIFIED` | 422 | A line's billable hours are above its verified hours (an extras line: above its own bound) | `line`, `max` (thousandths) | BR-BIL-009 | UC-BIL-007 (E4) |
| `BIL_HOURS_NOT_VALIDATED` | 409 | A day of the period is not `VALIDADO` in payroll, so its hours are not verified | `from`, `to` (the first and last such day) | BR-BIL-008, BR-PRL-023 | UC-BIL-004 (E3), UC-BIL-008 (E4), UC-BIL-010 (E4) |
| `BIL_RATE_CHANGED` | 409 | A line's rate in force at the period's end is not the pre-invoice's any more | `line`, `rate` (cents, the one in force) | BR-BIL-010 | UC-BIL-010 (E3) |
| `BIL_REVIEWER_IS_AUTHOR` | 403 | The reviewer generated or changed the pre-invoice | none | BR-BIL-009, BR-APR-002 | UC-BIL-009 (E4) |
| `BIL_STATUS_INVALID` | 409 | The action is not allowed in the pre-invoice's status | `status` | BR-BIL-004 | UC-BIL-007 (E3), UC-BIL-008 (E3), UC-BIL-009 (E3), UC-BIL-010 (E6), UC-BIL-011 (E3) |

### CLI

The codes of UC-CLI-001..009 (customers, increment 7a, designed and built 2026-11-24; module `partners`, package `partners.cli`, enum `CliErrorCode`), and since slice 20b those of a service contract's lines and rates (UC-CLI-015 as revised, UC-CLI-023..025). A body that names an unknown, inactive or unusable account or dimension answers the generic field codes; the customer's own state answers the codes below.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `CLI_CLEANUP_REFUSED` | 409 | A clean-up names customers that cannot be stopped; nothing changes | `customers` (list of `{code, reason}` by code, the reason `HAS_BALANCE` or `STATUS`) | BR-CLI-015, BR-CLI-009 | UC-CLI-014 (E3) |
| `CLI_CONTRACT_LINE_KIND_INVALID` | 422 | A contract line's fields do not fit its kind: a `PUESTO` without schedule, shift or monthly hours, a `RENTA` without quantity, or an item that is not an active `SERVICIO` | `line` (1-based), `reason` (`FIELDS`, `NOT_SERVICE`) | BR-BIL-005 | UC-CLI-023 (E4) |
| `CLI_CONTRACT_PROJECT_REQUIRED` | 422 | A contract with a `PUESTO` line names no project | `contract` (its reference) | BR-BIL-005, BR-CLI-016 | UC-CLI-015 (E6), UC-CLI-023 (E5) |
| `CLI_FINAL_CONSUMER_FIXED` | 409 | The customer is the company's consumer final: the fields named cannot change, or it cannot be stopped | `fields` (the body's fields refused; absent for a stop) | BR-CLI-007 | UC-CLI-004 (E7), UC-CLI-008 (E6) |
| `CLI_HAS_BALANCE` | 409 | The customer has a receivables balance, so it cannot be made `INACTIVO` or `BLOQUEADO`; asked of `partners.api.CustomerHolds` (implemented by `sales` from `customer_balance`, increment 7b-1) | `balance` (cents) | BR-CLI-009 | UC-CLI-008 (E5, designed and coded with 7a; live with 7b-1, tested under UC-SAL-003) |
| `CLI_NOT_QUALIFIED` | 422 | The customer lacks what validation needs, at validation or again at final approval; in a batch's bulk step, some members do | `missing` (list of `FISCAL_VERIFIED`, `EXEMPTION_EXPIRED`); in a batch, `members` (list of `{code, missing}`) | BR-CLI-010, BR-CLI-014 | UC-CLI-005, UC-CLI-006 (E5), UC-CLI-012, UC-CLI-017 |
| `CLI_RATE_BEFORE_BILLED` | 422 | A new rate starts on or before the end of the line's last billed period | `billedThrough` (ISO date) | BR-BIL-006 | UC-CLI-024 (E4) |
| `CLI_STATUS_INVALID` | 409 | The action is not allowed in the customer's status; in a batch's bulk step, no member waits at the step | `status`; in a batch, `step` (`VALIDATION`, `APPROVAL`) | BR-CLI-001, BR-CLI-014, BR-CLI-016 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015 (E5), UC-CLI-017, UC-CLI-018; UC-CLI-023 (E3), UC-CLI-024 (E3) |

### COA

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `COA_ACCOUNT_HAS_BALANCE` | 422 | A balance-sheet posting account with a balance over every dated line is inactivated | `account` (code), `balance` (cents, absolute), `side` (`DEBIT`, `CREDIT`) | BR-COA-009 | UC-COA-008 |
| `COA_ACCOUNT_HELD` | 422 | A system role named an account another module holds: a bank account's ledger account, or one beside it for the receivables, suppliers or inventory role; since slice 12a stage 3 (2026-12-02) also an account a catalogue node or a product names as inventory, sales or cost, for a role of another kind | `account` (code), `holder` (`BANK_ACCOUNT`; `ITEM_ACCOUNT` since slice 12a stage 3) | BR-TRE-007, BR-INV-015 | UC-COA-007 |
| `COA_ACCOUNT_INACTIVE` | 422 | A system role named an inactive account | `account` (code) | BR-COA-007 | UC-COA-007 |
| `COA_ACCOUNT_NOT_POSTING` | 422 | Control settings sent for a grouping account, or a system role named one | none; `account` (code) for UC-COA-007 | BR-COA-004, BR-COA-007 | UC-COA-004, UC-COA-007 |
| `COA_ACCOUNT_ROLE_TAKEN` | 422 | A system role named an account another role of the company already names (one role per account; fix round of 7d, 2026-11-26) | `account` (code), `role` (the role that names it) | BR-COA-007 | UC-COA-007 |
| `COA_ACCOUNT_STATUS_INVALID` | 409 | The account is already in the state asked for | `status` (the state it is in) | BR-COA-009 | UC-COA-008, UC-COA-009 |
| `COA_CODE_IN_USE` | 409 | An account has the new code, or a code that begins with it | `account` (the code found) | BR-COA-006 | UC-COA-005 |
| `COA_CODE_NOT_UNDER_PARENT` | 422 | The new code is not the parent's followed by the digits of the next level | `parentCode`, `length` (the length it must have) | BR-COA-006 | UC-COA-005 |
| `COA_DEFAULT_DIMENSION_INACTIVE` | 422 | A default cost centre, business line or project sent for an account is inactive | `field`, `code` (the value's) | BR-DIM-002 | UC-COA-004 |
| `COA_GROUP_HAS_ACTIVE_CHILD` | 409 | A grouping account with an active sub-account is inactivated | `account` (code) | BR-COA-009 | UC-COA-008 |
| `COA_INACTIVATION_HELD` | 409 | A system role, an item, a catalogue node, a bank account, a supplier, a customer or an asset class names the account it is asked to inactivate (distinct from `COA_ACCOUNT_HELD`, which refuses a role) | `account` (code), `holder` (`SYSTEM_ROLE`, `ITEM`, `ITEM_CLASS`, `BANK_ACCOUNT`, `SUPPLIER`, `CUSTOMER`, `ASSET_CLASS`), `holderCode` | BR-COA-009 | UC-COA-008 |
| `COA_PARENT_INACTIVE` | 422 | A sub-account asked under an inactive account; since slice T1-inact an account reactivated under one | none | BR-COA-006, BR-COA-009 | UC-COA-005, UC-COA-009 |
| `COA_PARENT_NOT_GROUP` | 422 | A sub-account asked under a posting account | none | BR-COA-006 | UC-COA-005 |

### DIM

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `DIM_BRANCH_CODE_NOT_UNDER_REGION` | 422 | A branch's code does not begin with its region's code | `region` (the region's code) | BR-ORG-001, BR-DIM-003 | UC-DIM-002 |
| `DIM_BRANCH_ESTABLISHMENT_INACTIVE` | 422 | An active branch cannot point to an inactive FEL establishment, nor be reactivated on one | `establishment` (its code) | BR-ORG-003 | UC-DIM-002, UC-DIM-003 |
| `DIM_CODE_TAKEN` | 409 | Another value of the kind has the code | `code` | BR-DIM-003 | UC-DIM-002 |
| `DIM_REGION_HAS_BRANCHES` | 409 | A region with branches cannot be deleted | `branches` (their number) | BR-DIM-001 | UC-DIM-004 |
| `DIM_VALUE_IN_USE` | 409 | Journal lines carry the value, so it can only be made inactive | none | BR-DIM-001 | UC-DIM-004 |
| `DIM_VALUE_IS_ACCOUNT_DEFAULT` | 409 | An account names the value as its default | `account` (the code of the first such account) | BR-DIM-002 | UC-DIM-004 |

### FIN

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `FIN_EXPORT_TOO_LARGE` | 422 | A CSV of a book would hold more lines than one download allows | `max` (lines) | none (a limit of the export, UseCase-FIN.md) | UC-FIN-002, UC-FIN-003, UC-FIN-010, UC-REP-001, UC-INV-039 (slice 17-rest, designed 2026-12-10) |

### INT

The codes of the received DTEs (increment 10b: UC-INT-001..003 and UC-INT-006 built with stage 1, UC-INT-004 and UC-INT-005 with stage 2). The row's analysis findings (`SUPPLIER_UNKNOWN`, `VAT_DIFFERS`, …) are values of a success payload, not codes of this registry (`UseCase-INT.md`, "Error Codes Used"). Recording a row also answers UC-PAY-003's codes unchanged (UC-INT-004), and a bulk record carries them inside `INT_BULK_ROW_REFUSED` (UC-INT-005). Slice 17-rest (designed 2026-12-10) adds `INT_DTE_LINES_MISMATCH` (an XML's lines, UC-INT-002 as revised) and `INT_MAP_PRODUCT_NOT_ALLOWED` (the item map, UC-INT-012). Slice 16a (2026-12-11) adds `INT_RATE_EXISTS` (the exchange rates, UC-INT-010), declared by `ledger`, which owns the table and serves the use case.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `INT_BULK_ROW_REFUSED` | 422 | One invoice of a bulk record was refused by purchasing or the ledger, so nothing of the request was recorded | `row` (its position in the batch), `rowId`, `reason` (the refusing code, e.g. `PAY_CREDIT_LIMIT_EXCEEDED`), `reasonParams` (that code's params; for `VALIDATION_FAILED`, its `fieldErrors`) | BR-INT-005 | UC-INT-005 (E5) |
| `INT_DTE_LINES_MISMATCH` | 422 | A row of an XML import carries lines whose totals differ from the row's total by more than one cent, so nothing of the import was stored | `row` (its position in the request, from 1), `expected` (the row's total, cents), `actual` (the lines' sum, cents) | BR-INT-009 | UC-INT-002 (E6) |
| `INT_MAP_PRODUCT_NOT_ALLOWED` | 422 | The item an equivalence would map to is not an active good for purchase | `productId`, `reason` (`INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE`) | BR-INT-010, BR-INV-017 | UC-INT-012 (E4) |
| `INT_RATE_EXISTS` | 409 | The company already has an exchange rate of that currency and date; a rate is recorded once and never changed | `id`, `currency`, `rateDate`, `rate` (decimal string), `source` (of the stored rate) | BR-INT-003 | UC-INT-010 (E3) |
| `INT_RATE_IN_USE` | 409 | A document converted at the rate, so it is not voided (a posted supplier invoice; later an import file) | `document` (its kind) | BR-INT-014 | UC-INT-018 (E5), slice 16b |
| `INT_RATE_VOIDED` | 409 | The rate was voided already | none | BR-INT-014 | UC-INT-018 (E3), slice 16b |
| `INT_ROW_MISMATCH` | 422 | The invoice sent is not the row's DTE: its supplier, series, number, authorisation, date, total, (since slice 17-rest stage 5) IDP or (since slice 11a-1) DTE type differs from the row's, or it claims IVA credit on a small taxpayer's DTE (`FPEQ`); also when the supplier's NIT changed between the analysis and the supplier's lock | `field` (`supplierId`, `dteSeries`, `dteNumber`, `dteAuthorization`, `invoiceDate`, `total`, `idp` (since slice 17-rest stage 5), `dteType`, `vatCredit`), `expected` (the row's value; `false` for `vatCredit` on an `FPEQ`; for `supplierId` the supplier the NIT names now, or `null`) | BR-INT-005 | UC-INT-004 (E4) |
| `INT_ROW_NOT_READY` | 409 | A row of a bulk record is no longer ready for it (its analysis now is not `LISTA` with `bulkReady`), so nothing was recorded | `row` (position), `rowId`, `status`, `issues` (codes) | BR-INT-004, BR-INT-005 | UC-INT-005 (E4) |
| `INT_ROW_STATUS_INVALID` | 409 | The row's state now does not allow the action: it is recorded only when `LISTA` or `CON_OC`, and discarded unless already discarded or recorded with a live invoice | `status`, `issues` (codes) | BR-INT-004, BR-INT-005 | UC-INT-004 (E3), UC-INT-006 (E4) |

### INV

The codes of UC-INV-001..011 and, built with slice 12a stage 1 (UC-INV-012..014), `INV_CLASS_HAS_ACTIVE_CHILDREN`, `INV_CLASS_PARENT_INACTIVE` and `INV_ITEM_ACCOUNT_NOT_ALLOWED`; with stage 2b (2026-12-02) `INV_PRODUCT_HAS_HISTORY` and `INV_PRODUCT_KIND_CHANGED`; with slice 12b (2026-12-03) `INV_INVENTORY_ACCOUNT_FIXED`; with slice 12a-2 stage 2 (2026-12-03) `INV_PRODUCT_NOT_FOR_PURCHASE` and `INV_PRODUCT_NOT_FOR_SALE`; with slice 12d stage 1 (2026-12-07) `INV_PRICE_BELOW_COST`; with slice 12f (2026-12-08) `INV_INVENTORY_ACCOUNT_MISSING`, `INV_OPENING_HAS_MOVEMENTS`, `INV_OPENING_MOVED` and `INV_OPENING_STATUS_INVALID`; with slice 12g stage 1 (2026-12-08) `INV_IMPORT_BARCODE_TAKEN`, `INV_IMPORT_CLASS_UNKNOWN` and `INV_IMPORT_NODE_NAME_MISMATCH`; with T-PRICE stage 1 (2026-12-08) `INV_MARGIN_COST_MISSING`; with T-PRICE stage 2 (2026-12-08) `INV_PRICE_BATCH_LINE_REFUSED`.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `INV_ADJUSTMENT_STATUS_INVALID` | 409 | The action is not allowed in the stock adjustment's status (already applied or rejected) | `status` | BR-INV-030 | UC-INV-033, UC-INV-034 (slice 17-adj, designed) |
| `INV_ADJUSTMENT_VALUE_REQUIRED` | 422 | An entry line of the adjustment has no value and the approval sends none for it | `line` (1-based) | BR-INV-031 | UC-INV-033 (slice 17-adj, designed) |
| `INV_CLASS_HAS_ACTIVE_CHILDREN` | 409 | A catalogue node with active child nodes is not deactivated | `count` (the active children) | BR-INV-014 | UC-INV-014 |
| `INV_CLASS_PARENT_INACTIVE` | 409 | An inactive node whose parent is inactive is not reactivated | none | BR-INV-014 | UC-INV-014 |
| `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` | 422 | The consumption account of an internal consumption adjustment is not one BR-INV-032 allows | `reason` (`NOT_POSTING`, `INACTIVE`, `NOT_EXPENSE`, `SYSTEM_ROLE`, `SUBLEDGER_GROUP`, `BANK_ACCOUNT`, `ITEM_ACCOUNT`) | BR-INV-032 | UC-INV-032, UC-INV-033 (slice 17-adj, designed) |
| `INV_IMPORT_BARCODE_TAKEN` | 409 | A new row of an item import names a barcode another product of the company already holds; the chunk is refused whole | `row` (1-based in the chunk), `product` (code of the product that holds it) | BR-INV-033 | UC-INV-036 (slice 12g); UC-INV-035 answers it per row |
| `INV_IMPORT_CLASS_UNKNOWN` | 422 | A new row of an item import names a class the company does not have (the import never creates a class: its accounts are set first) | `row` (1-based in the chunk), `classCode` | BR-INV-033 | UC-INV-036 (slice 12g); UC-INV-035 answers it per row |
| `INV_IMPORT_NODE_NAME_MISMATCH` | 409 | A new row of an item import names a family or subfamily code that exists under its parent, or appears earlier in the chunk, with another name | `row` (1-based in the chunk), `path` (the node's path, `AB/BEB` or `AB/BEB/AGU`) | BR-INV-033 | UC-INV-036 (slice 12g); UC-INV-035 answers it per row |
| `INV_INSUFFICIENT_STOCK` | 422 | The stock of the product at the branch is below the quantity asked | `product` (code), `branch` (code), `available`, `requested` (thousandths) | BR-INV-002 | UC-INV-009, UC-INV-010; UC-SAL-003 (through `inventory.api.StockEntries.saleOut`, increment 7b-1); UC-SAL-041 (a note's returned goods sold since, through `StockEntries.saleNoteReturnVoidable` and the certifier's answers, slice 15d stage 3) |
| `INV_INVENTORY_ACCOUNT_FIXED` | 409 | The item has stock movements: its inventory account was fixed at the first one and does not change | `accountId` (the fixed account) | BR-INV-015 | UC-INV-005 (since slice 12b) |
| `INV_INVENTORY_ACCOUNT_MISSING` | 422 | A line's product has no inventory account: neither the item, nor a node above it, nor the `INVENTORY` role names one | `product` (code) | BR-INV-015, BR-INV-021 | UC-INV-021 (slice 12f) |
| `INV_ITEM_ACCOUNT_NOT_ALLOWED` | 422 | An account a node or an item names is not one BR-INV-015 allows | `field` (`inventoryAccountId`, `salesAccountId`, `costAccountId`), `reason` (`NOT_POSTING`, `NATURE`, `OTHER_ROLE`, `BANK_ACCOUNT`, `SUBLEDGER_GROUP`) | BR-INV-015 | UC-INV-013, UC-INV-014; since stage 2a UC-INV-004, UC-INV-005 |
| `INV_MARGIN_COST_MISSING` | 422 | A price asked as a margin on a cost source the product has no cost of: no stock at the branch (for the base, at any branch without its own price) for `AVERAGE`, never bought for `LAST_PURCHASE`, or a service; nothing saved | `productId`, `costSource` (`AVERAGE`, `LAST_PURCHASE`) | BR-INV-040 | UC-INV-024 (E7), UC-INV-025 (E6); inside `INV_PRICE_BATCH_LINE_REFUSED` for UC-INV-042 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | A stock movement would be dated before the last movement of its product and branch (one dated later exists); answered by `inventory.api.StockEntries` under the product's lock, never by the trigger | `product` (code), `lastDate` (ISO date) | BR-INV-009 | UC-PAY-003, UC-PAY-004; UC-SAL-003, UC-SAL-004 (increment 7b-1); UC-INV-021 (slice 12f: a reload before a voided load's exit); UC-SAL-038 (slice 15d stage 3: a note's return) |
| `INV_OPENING_HAS_MOVEMENTS` | 409 | A line's product already has stock movements at the load's branch (a voided load's pair aside); checked under the product's lock | `line` (1-based), `product` (code) | BR-INV-021 | UC-INV-021 (slice 12f) |
| `INV_OPENING_MOVED` | 409 | A movement follows one of the load's `APERTURA` at its branch, so the load is not voided | `product` (code, the first in id order) | BR-INV-022 | UC-INV-022 (slice 12f) |
| `INV_OPENING_STATUS_INVALID` | 409 | The opening load is not in the status the action needs (already voided) | `status` | BR-INV-022 | UC-INV-022 (slice 12f) |
| `INV_PRICE_BATCH_LINE_REFUSED` | 422 | One line of a price batch was refused, so nothing of the batch was written and no number taken | `line` (its position, from 0), `productId`, `reason` (the refusing code: `RESOURCE_NOT_FOUND`, `INV_PRODUCT_NOT_FOR_SALE`, `VERSION_CONFLICT`, `INV_MARGIN_COST_MISSING`, `VALIDATION_FAILED`), `reasonParams` (that code's params; for `VALIDATION_FAILED`, its `fieldErrors`) | BR-INV-040 | UC-INV-042 (E3) |
| `INV_PRICE_BELOW_COST` | 409 | A price's store-segment price (the higher of the SOCIO's and the EMPLEADO's rates, BR-INV-026), net of IVA, falls below the product's average cost at one branch or more, and the request did not confirm it; raised only for a user with `stock_cost.read` | `branches`: `[{branch (code), unitPrice, averageCost, netPrice}]` by branch code; for a batch, `lines`: `[{line, productId, branches}]` in the order sent | BR-INV-026 | UC-INV-024, UC-INV-025, UC-INV-042 (E4) |
| `INV_PRODUCT_HAS_HISTORY` | 409 | The kind of a product with history does not change | `history` (those of `STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT`, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`, `CONTRACT_LINE` that exist, in that order; `CONTRACT_LINE` since slice 21a, backlog B-008) | BR-INV-010, BR-BIL-005 | UC-INV-005 (since slice 12a stage 2b) |
| `INV_PRODUCT_KIND_CHANGED` | 409 | A product a document names is no longer of the kind the document read, under its lock (its kind changed while the document was being recorded); answered by `inventory.api` (`StockEntries.purchaseIn`, `StockEntries.saleOut`, `Products.shareServices`, since slice 12b `ItemAccounts.fixInventory`), never by a trigger | `product` (code) | BR-INV-003, BR-INV-010 | UC-PAY-003 (and UC-INT-004 through it; UC-INT-005 records no inventory line), UC-SAL-003 (since slice 12a stage 2b); UC-SAL-038 (slice 15d stage 3) |
| `INV_PRODUCT_NOT_FOR_CONSUMPTION` | 422 | A line of an internal consumption adjustment names a product not available for internal consumption; checked at the request and again at the approval | `line` (1-based), `product` (code) | BR-INV-032, BR-INV-017 | UC-INV-032, UC-INV-033 (slice 17-adj, designed) |
| `INV_PRODUCT_NOT_FOR_PURCHASE` | 422 | A purchase line names a product that is not available for purchase; checked at validation and again under the product's lock (`inventory.api.ItemAccounts.fixInventory` for an invoice, the order's share lock) | `product` (code); `lineNo` when refused at validation, absent when refused under the lock | BR-INV-017 | UC-PUR-003, UC-PUR-004, UC-PAY-003 (and UC-INT-004 through it) |
| `INV_PRODUCT_NOT_FOR_SALE` | 422 | A sale line names a product that is not available for sale; checked at validation and again under the product's lock (`Products.shareServices`, `StockEntries.saleOut`) | `product` (code); `lineNo` when refused at validation, absent when refused under the lock | BR-INV-017 | UC-SAL-003 (the counter included) |
| `INV_RETURN_STOCK_VALUE` | 422 | A return of purchased stock to its supplier leaves at the cost its purchase came in at, and the stock holds less value than that, or the return empties the stock and leaves value behind (a quantity of 0 with a value, which no reader of the stock handles; provisional, to the accountant) | `product` (code), `branch` (code), `stockValue`, `returnValue` (cents) | BR-PAY-049, BR-INV-001 | UC-PAY-050 (through `inventory.api.StockEntries.purchaseReturn`, slice 14d-1); UC-SAL-041 (taking a sale note's returned goods out again, `saleNoteReturnVoid`, slice 15d stage 3) |
| `INV_SYSTEM_ACCOUNT_MISSING` | 422 | A system role an adjustment's entry posts to names no account | `role` (`INVENTORY_ADJUSTMENT`) | BR-COA-007, BR-INV-031 | UC-INV-033 (slice 17-adj, designed) |
| `INV_TRANSFER_STATUS_INVALID` | 409 | The action is not allowed in the stock transfer's status | `status` | BR-INV-005 | UC-INV-010, UC-INV-011 |

### JRN

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `JRN_ACCOUNT_INACTIVE` | 422 | Line uses an inactive account | `account` (code) | BR-JRN-011 | UC-JRN-001 |
| `JRN_ACCOUNT_NOT_POSTING` | 422 | Line uses a grouping account | `account` (code) | BR-JRN-003 | UC-JRN-001 |
| `JRN_ACCOUNT_REQUIRES_DIMENSION` | 422 | Retired 2026-11-20, never reused: a line used an account that required a dimension, which a line could not carry yet; replaced by `JRN_LINE_DIMENSION_REQUIRED` | `account` (code) | BR-JRN-009 (superseded) | none |
| `JRN_ENTRY_BELONGS_TO_DOCUMENT` | 409 | The entry was posted for a document and is voided only from it | `documentType` (`BANK_MOVEMENT`, `SUPPLIER_INVOICE`, `SUPPLIER_PAYMENT`; `SALE` with increment 7b-1; `CASH_DEPOSIT_CORRECTION` since 10a-2 stage 1 (built 2026-11-27), `RECEIPT_RETURN` since stage 2 (built 2026-11-27); `STOCK_OPENING` since slice 12f), `documentId` | BR-JRN-014 | UC-JRN-004 |
| `JRN_ENTRY_IS_REVERSAL` | 422 | A reversal entry cannot be voided | none | BR-JRN-008 | UC-JRN-004 |
| `JRN_ENTRY_NOT_POSTED` | 409 | The entry is not in state POSTED (already voided) | none | BR-JRN-008 | UC-JRN-004 |
| `JRN_ENTRY_UNBALANCED` | 422 | Debits and credits differ | `debit`, `credit` (cents) | BR-JRN-001 | UC-JRN-001 |
| `JRN_LINE_BOTH_SIDES` | 422 | A line has both a debit and a credit | `line` (1-based) | BR-JRN-002 | UC-JRN-001 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | A line carries an inactive branch, cost centre, business line or project | `line` (1-based), `dimension` (`BRANCH`, `COST_CENTER`, `BUSINESS_LINE`, `PROJECT`), `code` | BR-JRN-013 | UC-JRN-001 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | A line's account requires a dimension the line does not carry | `line` (1-based), `account` (code), `dimension` (`COST_CENTER`, `BUSINESS_LINE`, `PROJECT`) | BR-JRN-013 | UC-JRN-001 |
| `JRN_LINE_NO_AMOUNT` | 422 | A line has neither a debit nor a credit | `line` (1-based) | BR-JRN-002 | UC-JRN-001 |
| `JRN_PARTNER_KIND_MISMATCH` | 422 | A line of a manual entry is on an account that requires a partner of another kind than the one the entry names (an entry names one partner, so lines on a customers' and a suppliers' account cannot meet) | `line` (1-based), `account` (code), `partnerKind` (the account's: `CUSTOMER`, `SUPPLIER`) | BR-JRN-017 | UC-JRN-001 |
| `JRN_PARTNER_REQUIRED` | 422 | A line of a manual entry is on an account that requires a partner and the entry names none | `line` (1-based), `account` (code), `partnerKind` (`CUSTOMER`, `SUPPLIER`) | BR-JRN-017 | UC-JRN-001 |
| `JRN_PERIOD_CLOSED` | 409 | The period of the date is closed (on a void, the period of the reversal's date) | `year`, `month` | BR-JRN-004 | UC-JRN-001, UC-JRN-004 |
| `JRN_PERIOD_FUTURE` | 409 | The period of the date is a month the calendar has not reached (`FUTURE`); a month that has started opens instead (slice 13a) | `year`, `month` | BR-PER-006 | UC-JRN-001 (E22), and every module's posting through `ledger.api.Postings` |
| `JRN_PERIOD_MISSING` | 409 | No period has been opened for the date (on a manual entry's void, the reversal's date, slice 12e) | `year`, `month` | BR-PER-004 | UC-JRN-001, UC-JRN-004 |
| `JRN_REVERSAL_DATE_BEFORE_ENTRY` | 422 | A manual entry's void names a reversal date before the entry's own date | `date` (the entry's, ISO) | BR-JRN-008 | UC-JRN-004 |
| `JRN_TOO_FEW_LINES` | 422 | Fewer than two lines | `minimum` | BR-JRN-002 | UC-JRN-001 |
| `JRN_VOID_BY_AUTHOR` | 422 | The person recorded, issued or prepared the document, or posted the manual entry, so cannot void it; another person voids it. Declared in `ledger` (`ledger.api.refuseVoidByAuthor`), the lowest module every void that reverses an entry shares | `document` (`SALE`, `RECEIPT`, `SUPPLIER_INVOICE`, `SUPPLIER_PAYMENT`, `BANK_MOVEMENT`, `JOURNAL_ENTRY` for a manual entry; from 7d `CASH_DEPOSIT`; from 10a `CARD_SETTLEMENT`; `CASH_DEPOSIT_CORRECTION` since 10a-2 stage 1 (built 2026-11-27), `RECEIPT_RETURN` since stage 2 (built 2026-11-27); `DEPRECIATION_RUN` and `FIXED_ASSET`, a mistaken opening asset's void, since slice 19a (built 2026-12-08); `STOCK_OPENING` since slice 12f (built 2026-12-08); `FIXED_ASSET_MOVEMENT`, an asset's write-off, since slice 19b stage 2 (built 2026-12-08); `CASH_SHORTAGE_REPAYMENT`, a cashier's shortage repayment, since slice 15b stage 5; `YEAR_CLOSE`, a year's closing, since slice 22; `PAYROLL_PAYMENT`, a payroll run's payment, since slice 20e; `PAYROLL_CONTRIBUTION_PAYMENT`, a month's IGSS or IRTRA payment, since slice 20g) | BR-APR-007 | UC-JRN-004, UC-TRE-008, UC-PAY-004, UC-PAY-010, UC-SAL-004, UC-SAL-010; UC-POS-006 (7d); UC-TRE-018 (10a); UC-POS-011, UC-SAL-012 (10a-2, built 2026-11-27); UC-AST-005, UC-AST-009 (19a, built 2026-12-08); UC-INV-022 (slice 12f, built 2026-12-08); UC-AST-015 (slice 19b stage 2); UC-AST-016 (slice 19c, `FIXED_ASSET_MOVEMENT`: the cancellation of a sale authorisation); UC-POS-019 (slice 15b stage 5, `CASH_SHORTAGE_REPAYMENT`); UC-PAY-034 (E4, an advance's refund, `document` `ADVANCE_REFUND`; slice 14c-1 stage c); UC-JRN-006 (E4, a year's closing, `document` `YEAR_CLOSE`; slice 22); UC-PRL-029 (E2, slice 20e); UC-PRL-032 (E2, slice 20g) |
| `JRN_YEAR_CLOSED` | 409 | A line on a result account (family 4 to 6) is dated in a year whose closing entry stands, or the void of an entry with such a line would be dated in it; the closing is voided first (slice 22) | `year` | BR-JRN-021 | UC-JRN-001, UC-JRN-004 and every posting of another module |

### ORG

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `ORG_ESTABLISHMENT_CODE_TAKEN` | 409 | Another FEL establishment of the company has the code | `code` | BR-ORG-003 | UC-ORG-003 |
| `ORG_ESTABLISHMENT_IN_USE` | 409 | An establishment an active branch points to cannot be made inactive | `branches` (their number) | BR-ORG-003 | UC-ORG-004 |
| `ORG_EXPORT_EXPIRED` | 410 | The export's seven days have passed and its file is gone | none | BR-ORG-005 | UC-ORG-007 |
| `ORG_EXPORT_NOT_READY` | 409 | The export is still being prepared or failed: there is no file to download | none | BR-ORG-004 | UC-ORG-007 |
| `ORG_EXPORT_RUNNING` | 409 | An export of the company is already being prepared | none | BR-ORG-004 | UC-ORG-005 |

### PAY

The codes of UC-PAY-001..005 (supplier invoices and payables, increment 6c-1; module `purchasing`, package `purchasing.pay`) and UC-PAY-006..011 (supplier payments, increment 6c-2). A body that names an unknown, inactive or unusable branch, cost centre, product, account or order answers the generic field codes (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, ...); the supplier's own state is checked under its lock and answers the codes below. A supplier invoice also answers the ledger's codes of the posting it makes (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`) and the inventory's `INV_MOVEMENT_BEFORE_LAST`; a payment's approval answers the same ledger codes but `JRN_LINE_DIMENSION_INACTIVE` (its debit lines copy their invoices' credit lines and are not refused for an account or value inactive now, BR-JRN-015; `line` is 1 to n for the paid invoices and n + 1 for the bank), and the engine's `APR_SEGREGATION_OF_DUTIES`.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` | 422 | An adjustment line of a supplier payment, or since slice 14d-2 a regularisation note, names an account that cannot take it (slice 14b-5) | `line` (the adjustment's position, from 1; absent for a regularisation note); `reason`: `NOT_POSTING`, `INACTIVE`, `SYSTEM_ROLE`, `HELD`, `GROUP` | BR-PAY-043, BR-PAY-051 | UC-PAY-008 E17, UC-PAY-009 E17, UC-PAY-054 E5 |
| `PAY_ADVANCE_CONFIRMATION_REQUIRED` | 422 | The supplier has an open advance (paid, with a balance) and the invoice neither applies one nor says it is independent of them (`independentOfAdvance`, N-13 a) (slice 14c-1); a bulk record of received DTEs refuses such a row (UC-INT-005) | `advances` (the open advances' numbers) | BR-PAY-032 | UC-PAY-003 (E24), UC-INT-005 |
| `PAY_ADVANCE_IN_USE` | 409 | The advance is held: a payment pending approval already pays it, so another payment cannot name it and it cannot be cancelled; or (stages b and c) an invoice applies it or a refund returns part of it, so the payment that paid it cannot be voided; or a later invoice applies the ISR to recover an invoice left on it, so that invoice cannot be voided first, nor while a live refund returned it (slice 14c-1) | `advance` (number); `document` (the pending payment's, the invoice's or the refund's number) | BR-PAY-045, BR-PAY-032, BR-PAY-031 | UC-PAY-008 (E16), UC-PAY-009 (E14), UC-PAY-040 (E4), UC-PAY-010 (E13, an invoice or a live refund; `document` its number), UC-PAY-004 (E18, a live refund returned the ISR to recover, `document` its `RAN` number, else a later invoice applies it) |
| `PAY_ADVANCE_NOT_ALLOWED` | 422 | The advance cannot go on this document (slice 14c-1) | `reason`: `SUPPLIER` (another supplier's), `BRANCH` (another branch's), `KIND` (an import's on an invoice, which 16 settles; an employee's on a supplier's payment, or a supplier's on an employee's), `EMPLOYEE` (another employee's advance, slice 14c-2), `ORDER` (an order's advance on an invoice of another order), `DATE` (an advance dated after the invoice), `BALANCE` (nothing left to apply), `ACCOUNT` (the account the advance lives on is not an active posting account or requires a dimension, at a payment's approval or an invoice's posting, or an invoice's line debits it, or at a refund's record; with `account`), `BRANCH_INACTIVE` (the advance's branch is inactive at a refund's record, with `branch`; slice 14c-1 part c); `advance` (number) | BR-PAY-045, BR-PAY-032, BR-PAY-018, BR-PAY-031 | UC-PAY-003 (E25), UC-PAY-012 (E10), UC-PAY-008 (E15), UC-PAY-009 (E14, E16), UC-PAY-033 (E4: `KIND`, an employee's advance; `ACCOUNT`; `BRANCH_INACTIVE`) |
| `PAY_ADVANCE_STATUS_INVALID` | 409 | The action is not allowed in the advance's status: pay one that is not `PENDIENTE_PAGO`, cancel one that is not, apply or refund one that is not `PAGADO` (slice 14c-1) | `status`, `advance` (number) | BR-PAY-045 | UC-PAY-003 (E25), UC-PAY-012 (E10), UC-PAY-008 (E15), UC-PAY-009 (E14), UC-PAY-010 (E12), UC-PAY-033 (E5), UC-PAY-040 (E3) |
| `PAY_AMOUNT_ABOVE_BALANCE` | 422 | A payment's amount for an invoice is above the invoice's balance less what its other payments pending approval hold | `line` (1-based), `invoice` (its number), `balance`, `pending`, `amount` (cents) | BR-PAY-013 | UC-PAY-008 |
| `PAY_BANK_ACCOUNT_CHANGED` | 409 | The payment's bank account names another ledger account than the one read when the payment was prepared, so it cannot be posted; it is rejected and prepared again | none | BR-PAY-018 | UC-PAY-009 |
| `PAY_BANK_ACCOUNT_INACTIVE` | 422 | The payment's bank account was deactivated since the payment was prepared | none | BR-PAY-006 | UC-PAY-009; UC-PAY-033 (E11, an advance's refund; slice 14c-1 stage c) |
| `PAY_BANK_AMOUNT_NOT_POSITIVE` | 422 | The payment's bank amount (total less ISR plus advances and adjustment debits less adjustment credits) is not above 0 | none | BR-PAY-018, BR-PAY-043 | UC-PAY-008 E19 |
| `PAY_BANK_NOT_VERIFIED` | 422 | A payment by transfer, ACH or electronic means for a supplier whose bank details are not verified | `method` | BR-PAY-015 | UC-PAY-008, UC-PAY-009 |
| `PAY_CHEQUE_DUPLICATE` | 409 | Another payment of the bank account that is not rejected has this cheque number (digits, ignoring leading zeros) | `payment` (its number); absent when two preparations raced and the database's index refused the second | BR-PAY-016 | UC-PAY-008 |
| `PAY_CITED_INVOICE_INVALID` | 422 | The invoice a credit note or a debit note cites is not one it may (slice 14d-1) | `reason`: `SUPPLIER` (another supplier's, unknown, or from abroad for a credit note), `STATUS` (not posted), `DATE` (dated after the note), `LINES` (a debit note has expense lines only), `ORDER` (a debit note has no purchase order) | BR-PAY-049, BR-PAY-050 | UC-PAY-050 (E3), UC-PAY-003 (E28) |
| `PAY_CREDIT_LIMIT_EXCEEDED` | 422 | The supplier's payables balance plus the invoice's total is above its credit limit | `limit`, `balance`, `total` (cents) | BR-PAY-003 | UC-PAY-003 |
| `PAY_CREDIT_NOTE_IN_USE` | 409 | The invoice has a live credit note or a live debit note citing it, so it is not voided: the note is voided first (slice 14d-1) | `note` (its number) | BR-PAY-049, BR-PAY-050 | UC-PAY-004 (E19) |
| `PAY_CREDIT_NOTE_STATUS_INVALID` | 409 | The action is not allowed in the credit note's status: void one that is voided (slice 14d-1) | `status` | BR-PAY-049 | UC-PAY-053 (E3) |
| `PAY_DESTINATION_BANK` | 422 | The payee's bank and the paying account's do not fit the method: ACH needs another bank, an electronic payment the same, and a bank with no code fits neither (slice 14b-5) | `method`; `reason`: `UNKNOWN`, `SAME`, `DIFFERENT` | BR-PAY-042 | UC-PAY-008 E18, UC-PAY-009 E18 |
| `PAY_DIFFERENCES_CHANGED` | 409 | The waiting invoice's differences with its purchase order are not those its round was opened on (the order or another invoice changed since), so the authorisation or rejection is refused; nothing is saved. The invoice is compared again instead (UC-PAY-014, user decision 2026-12-07) | none | BR-PAY-022 | UC-PAY-012, UC-PAY-013 |
| `PAY_DUPLICATE_AUTHORIZATION` | 409 | A live invoice of the company, of any supplier, already carries this DTE authorisation (since the 10b fix round, the user's decision 2026-11-28) | `invoice` (its number); absent when two records raced and the database's index `supplier_invoice_dte_authorization_uq` refused the second | BR-PAY-002 | UC-PAY-003 (E17); UC-INT-004 (E6), UC-INT-005 (E5, as `reason`) |
| `PAY_DUPLICATE_INVOICE` | 409 | A live invoice of the supplier already has this DTE series and number (ignoring case) | `invoice` (its number) | BR-PAY-002 | UC-PAY-003 |
| `PAY_EMPLOYEE_NOT_ACTIVE` | 422 | The employee is not active: an employee advance or a payment to the employee needs an active employee (slice 14c-2) | `employee` (code), `status` | BR-PAY-044 | UC-PAY-029 (employee advance), UC-PAY-008 (employee payee), UC-PAY-009 |
| `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` | 422 | The supplier is `EXTERIOR` and the document is not an import document in US dollars (every line `IMPORTACION`, `currency` `USD`); since slice 16b only those are accepted | none | BR-SUP-022, BR-PUR-022 | UC-PAY-003 (E21), slices T-SUP and 16b |
| `PAY_FUND_BALANCE_BELOW` | 422 | A petty-cash report's total, or the void of a restoring payment, is above the fund's ledger balance (slice 14c-3) | `available`, `total` | BR-PAY-048 | UC-PAY-043 (E9), UC-PAY-044 (E8), UC-PAY-010 (E12) |
| `PAY_FUND_CUSTODIAN_APPROVAL` | 422 | The custodian of a petty-cash fund approves the report that replenishes it or the payment that restores it: another person decides (slice 14c-3; the review's finding of 2026-12-12) | `fund` | BR-APR-007, BR-PAY-048 | UC-PAY-044 (E9), UC-PAY-062 (E9) |
| `PAY_FUND_NOT_ACTIVE` | 409 | The petty-cash fund is closed (slice 14c-3) | `status` | BR-TRE-019, BR-PAY-048 | UC-PAY-065 (E4), UC-PAY-043 (E8), UC-PAY-008 (E21) |
| `PAY_FUND_NOT_CUSTODIAN` | 403 | Only the fund's custodian records or discards its vouchers (slice 14c-3) | `fund` | BR-PAY-048 | UC-PAY-065 (E3), UC-PAY-066 (E3) |
| `PAY_FUND_OVER_AMOUNT` | 422 | The fund's open vouchers would exceed its authorised amount (slice 14c-3) | `available`, `amount` (cents) | BR-PAY-048 | UC-PAY-065 (E7), UC-PAY-046 (E8) |
| `PAY_FUND_PAYEE` | 422 | The payment's employee is not the custodian of a fund it restores: no active employee is linked to the fund's custodian user (slice 14c-3) | `fund` | BR-PAY-048 | UC-PAY-008 (E22) |
| `PAY_FUND_RESTORE_ABOVE` | 422 | A restoring line, or the void of a petty-cash report, would take the fund above its authorised amount (slice 14c-3) | `available` (cents) | BR-PAY-048 | UC-PAY-008 (E23), UC-PAY-046 (E7) |
| `PAY_INVOICE_PAID` | 409 | A posted payment applies to the invoice (its balance is below its total), so it cannot be voided | `balance`, `total` (cents) | BR-PAY-011 | UC-PAY-004 |
| `PAY_INVOICE_PAYMENT_PENDING` | 409 | A payment pending approval applies to the invoice, so it cannot be voided until the payment is rejected | `payment` (its number) | BR-PAY-011 | UC-PAY-004 (E12) |
| `PAY_INVOICE_STATUS_INVALID` | 409 | The action is not allowed in the supplier invoice's status (it was voided): its void, or its payment | `status`; for a payment also `invoice` (its number) | BR-PAY-011; BR-PAY-006 for a payment | UC-PAY-004, UC-PAY-008 |
| `PAY_INVOICE_WITHOUT_ORDER` | 422 | The supplier invoice bills no purchase order, so it cannot be compared with one again | none | BR-PAY-023 | UC-PAY-014 |
| `PAY_ISR_FULL_PAYMENT_REQUIRED` | 422 | A payment line on an invoice whose ISR suggestion is above 0 does not pay the invoice whole, or another pending or posted payment names the invoice (slice 14a) | `line` (1-based), `invoice` (its number), `total`, `isr` (cents) | BR-PAY-026 | UC-PAY-008 (E13), UC-PAY-009 |
| `PAY_ISR_WITHHELD_PAID` | 409 | A withholding of the supplier payment, or (slice 14c-1 stage b) the one an invoice withheld at an advance's application, is `EN_PAGO_SAT` or `PAGADA_SAT`, named by a payment to SAT that is pending or posted, so the payment or the invoice cannot be voided until that one is rejected or voided (slice 14a) | `satPayment` (its number), `status` | BR-PAY-028, BR-PAY-046 | UC-PAY-010 (E11), UC-PAY-004 (E15) |
| `PAY_NOTE_HELD` | 409 | A regularisation note's, or a credit note's, debit balance or payable is held by a payment pending approval or posted, so the note is not voided: the payment is voided or rejected first (slice 14d-2) | `note` (its number), `payment` (that payment's number) | BR-PAY-051, BR-PAY-052 | UC-PAY-059 (E4), UC-PAY-053 (E8) |
| `PAY_OFFSET_ABOVE_OPEN` | 422 | An offset or an ABONO application is above what its source holds open, less what the source's other pending and posted payments hold (slice 14d-2) | `line`, `source` (the note's number), `open`, `amount` (cents) | BR-PAY-052 | UC-PAY-008 (E21), UC-PAY-009 (E19) |
| `PAY_OFFSET_REQUIRES_INVOICE` | 422 | An offset or an ABONO application needs a line of the same payment that applies an invoice (V231 offsetEligible125; slice 14d-2) | none | BR-PAY-052 | UC-PAY-008 (E22) |
| `PAY_ORDER_NOT_OPEN` | 409 | The purchase order is neither `APROBADA` nor `FACTURADA_PARCIAL`, so it cannot be invoiced | `status` | BR-PUR-005 | UC-PAY-003 |
| `PAY_ORDER_UNDER_REVISION` | 409 | A revision of the purchase order waits for its approval, so no invoice may bill it, be authorised or be compared with it until the revision is approved, rejected or withdrawn (user decision 2026-12-07) | `revision` (its number) | BR-PUR-010 | UC-PAY-003 (E20), UC-PAY-012 (E9), UC-PAY-014 |
| `PAY_PAYEE_CHANGED` | 409 | The supplier's bank details (the payee: beneficiary, bank, account type, account number) changed since the payment was prepared; it stays pending, to be rejected and prepared again | | BR-PAY-020 | UC-PAY-009 |
| `PAY_PAYMENT_STATUS_INVALID` | 409 | The action is not allowed in the supplier payment's status (approve or reject a payment that is not pending, void one that is not posted) | `status` | BR-PAY-017, BR-PAY-019 | UC-PAY-009, UC-PAY-010, UC-PAY-011 |
| `PAY_QUANTITY_ABOVE_PENDING` | 422 | An invoice line bills more than its order line still has pending | `line` (1-based), `pending` (thousandths) | BR-PUR-004 | UC-PAY-003 |
| `PAY_RATE_MISSING` | 422 | A US dollar invoice's date has no stored rate, nor any of the 7 days before it | `date` | BR-INT-003, BR-PUR-022 | UC-PAY-003 (E27), slice 16b |
| `PAY_REFERENCE_FROZEN` | 409 | The bank reference of a payment to SAT (slice 14a), or of an ACH or electronic supplier payment (slice 14b), cannot change: its entry was matched in a bank reconciliation, open or closed | | BR-PAY-029 | UC-PAY-024 (E5), UC-PAY-025 (E5) |

| `PAY_REFERENCE_METHOD` | 422 | Only an ACH or electronic supplier payment's reference is completed after posting; a cheque's number and a transfer's reference never change (slice 14b) | `method` | BR-PAY-029 | UC-PAY-025 (E7) |
| `PAY_REFUND_ABOVE_BALANCE` | 422 | A refund above the advance's open balance (slice 14c-1) | `available` (cents) | BR-PAY-031 | UC-PAY-033 (E6) |
| `PAY_REFUND_STATUS_INVALID` | 409 | The action is not allowed in the refund's status: void one that is voided (slice 14c-1) | `status` | BR-PAY-031 | UC-PAY-034 (E3) |
| `PAY_REGULARISATION_STATUS_INVALID` | 409 | The action is not allowed in the regularisation note's status: approve or reject one that is not waiting, void one that is not posted, name one in a payment that is not posted (slice 14d-2) | `status` | BR-PAY-051 | UC-PAY-055, UC-PAY-056, UC-PAY-059 (E3), UC-PAY-008 (E23), UC-PAY-009 |
| `PAY_REPORT_ABOVE_BALANCE` | 422 | The receipts of an expense report exceed what the advance still holds (an overspend is refused, R-5 B) (slice 14c-2) | `available`, `total` | BR-PAY-047 | UC-PAY-043 (E10), UC-PAY-044 (E6) |
| `PAY_REPORT_ADVANCE_HAS_REPORT` | 409 | The advance already has a report pending approval or posted, one live report per advance (slice 14c-2) | `report` (number) | BR-PAY-047 | UC-PAY-043 (E6) |
| `PAY_REPORT_BALANCE_OPEN` | 409 | The advance still holds money beyond the report's receipts: invoices applied, a refund or more receipts come first, so the report settles it exactly (slice 14c-2) | `balance` | BR-PAY-047 | UC-PAY-044 (E6) |
| `PAY_REPORT_STATUS_INVALID` | 409 | The action is not allowed in the expense report's status: approve or reject one that is not waiting, void one that is not posted (slice 14c-2) | `status` | BR-PAY-047 | UC-PAY-044, UC-PAY-045, UC-PAY-046 (E3) |
| `PAY_RETURN_ABOVE_LINE` | 422 | A credit note's line returns or lowers more than the invoice's line still holds, with the live notes before it (slice 14d-1) | `line` (1-based in the note), `available` (thousandths for a return, cents for an amount) | BR-PAY-049 | UC-PAY-050 (E5) |
| `PAY_SAT_ACCOUNT_NOT_ALLOWED` | 422 | The account a payment to SAT of another tax would debit is not one that a tax role of BR-TAX-026 names (slice 14h) | `accountId` | BR-PAY-030 | UC-PAY-020 (E12) |
| `PAY_SAT_NOTHING_PENDING` | 422 | The month has no `PENDIENTE_SAT` withholding to pay to SAT (slice 14a) | `month` (`YYYY-MM`) | BR-PAY-027 | UC-PAY-020 (E4) |
| `PAY_SAT_PAYMENT_STATUS_INVALID` | 409 | The action is not allowed in the payment to SAT's status (approve or reject one that is not pending, void or complete the reference of one that is not posted) (slice 14a) | `status` | BR-PAY-027, BR-PAY-029 | UC-PAY-021, UC-PAY-022, UC-PAY-023, UC-PAY-024 |
| `PAY_SAT_REFERENCE_DUPLICATE` | 409 | Another live payment to SAT holds the BancaSAT reference on the bank account (slice 14a per company; since slice 14b per bank account, through the bank reference registry, BR-TRE-018) | `payment` (its number; absent when two requests raced and the registry's unique index refused the second) | BR-PAY-027, BR-PAY-029, BR-TRE-018 | UC-PAY-020 (E9), UC-PAY-024 (E6) |
| `PAY_SAT_TAX_TYPE_UNKNOWN` | 422 | The tax type of a payment to SAT of another tax is not one in force on its payment date (slice 14h) | `taxType`, `date` | BR-TAX-026 | UC-PAY-020 (E10) |
| `PAY_SAT_TOTAL_CHANGED` | 409 | The month's pending withholdings are not the total and the count the page showed, so the payment to SAT is not prepared (slice 14a) | `total` (cents), `count` (the current ones) | BR-PAY-027 | UC-PAY-020 (E5) |
| `PAY_STOCK_MOVED` | 409 | Another document moved the product at the branch after the invoice's stock entry (a transfer, an opening, a later purchase still recorded; a later purchase whose stock there is all undone does not count), so the invoice cannot be voided | `line` (1-based), `product` (code) | BR-PAY-011, BR-INV-012 | UC-PAY-004 |
| `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` | 422 | The supplier's own payables or IVA credit account that the invoice would post to is not allowed by BR-SUP-010 (a payables account not its role's or beside it, an IVA credit account not its role's itself; or another role names it, a bank account holds it, or the role names none), so it must be corrected on the supplier | `field` (`payablesAccountId`, `vatCreditAccountId`), `account` (code) | BR-SUP-010, BR-PAY-012 | UC-PAY-003 |
| `PAY_SUPPLIER_FISCAL_NOT_VERIFIED` | 422 | A payment that withholds ISR, or (slice 14c-1 stage b) an invoice that withholds it at an advance's application, for a supplier whose "perfil fiscal verificado" is not marked (slice 14a) | `supplier` (code) | BR-PAY-026, BR-PAY-046 | UC-PAY-008 (E12), UC-PAY-009, UC-PAY-003 (E26), UC-PAY-012 (E10) |
| `PAY_SUPPLIER_NOT_ACTIVE` | 422 | The invoice's or the payment's supplier is not `ACTIVO` | `supplier` (code), `status` | BR-PAY-001; BR-PAY-014 for a payment | UC-PAY-003; UC-PAY-008, UC-PAY-009 |
| `PAY_SUPPORT_NOT_ALLOWED` | 422 | A non-FEL invoice's support is not one it may cite (another supplier's, another person's, not confirmed, released or cited already), or (on its review) the invoice is voided or discarded, or reviewed already (slice 14b) | `reason` (`SUPPLIER`, `STATUS`, `OWNER`, `REVIEWED`) | BR-PAY-041 | UC-PAY-003 (E23), UC-PAY-037 (E4) |
| `PAY_SUPPORT_REQUIRED` | 422 | A non-FEL (`NOFEL`) invoice without its support (slice 14b) | none | BR-PAY-041 | UC-PAY-003 (E22) |
| `PAY_SUPPORT_REVIEW_BY_RECORDER` | 409 | The person who recorded the invoice marks its support reviewed, ADMIN included (slice 14b) | none | BR-PAY-041, BR-APR-002 | UC-PAY-037 (E5) |
| `PAY_SYSTEM_ACCOUNT_MISSING` | 422 | A system role the posting needs names no account | `role` (`INVENTORY`, `VAT_CREDIT`, `SUPPLIERS`; since slice 16e-a `COST_OF_SALES`, for a cost after an import's close with a part already sold; since slice 14a `ISR_WITHHELD`, for a payment with ISR; since slice 14h a tax type's role, for a payment to SAT of another tax) | BR-PAY-012, BR-COA-007 | UC-PAY-003; UC-PAY-008, UC-PAY-009; UC-PAY-020 (E11) |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | IVA credit asked for a supplier whose IVA regime is not `GENERAL_12`, or (since slice 11a-1) on a small taxpayer's DTE (`FPEQ`), or (since slice 14b) on a non-FEL document (`NOFEL`) | `vatRegime`, or `dteType` (`FPEQ`, `NOFEL`) | BR-PAY-008 | UC-PAY-003 |
| `PAY_VOUCHER_NOT_OPEN` | 422 | A voucher a petty-cash report names is not an open voucher of its fund (slice 14c-3) | `voucher`, `status` | BR-PAY-048 | UC-PAY-043 (E11) |
| `PAY_VOUCHER_STATUS_INVALID` | 409 | The voucher is not open: only an open one is discarded (slice 14c-3) | `status` | BR-PAY-048 | UC-PAY-066 (E4) |
| `PAY_WITHHOLDING_NOT_AVAILABLE` | 422 | The supplier's ISR must be withheld and its profile is not one the withholding at payment covers (since slice 14a only a NO_RESIDENTE regime, an OPCIONAL_SIMPLIFICADO one with mode NO_APLICA, or a mode AUTO or MANUAL with another regime) | `mode` (`isrWithholdingMode`), `regime` (`isrRegime`) | BR-PAY-010 | UC-PAY-003 |
| `PAY_WITHHOLDING_STATUS_INVALID` | 409 | The withholding is `ANULADA`, which takes no certificate (slice 14a) | `status` | BR-PAY-005 | UC-PAY-017 |

### PER

The codes of the designed use cases UC-PER-001..004; `PER_DOCUMENTS_PENDING` with increment 7b-1 (UC-PER-003 E7); since slice 13a UC-PER-005, UC-PER-006 and UC-PER-009, and `PER_CLOSE_WARNINGS`, `PER_PERIOD_FUTURE`, `PER_REOPEN_PENDING` and `PER_REOPEN_NOT_PENDING`. A reopening's approval also answers the engine's `APR_SEGREGATION_OF_DUTIES` (UC-PER-005).

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `PER_ALREADY_CLOSED` | 409 | The period is already closed | none | BR-PER-002 | UC-PER-003 |
| `PER_ALREADY_OPEN` | 409 | The period is already open (since slice 13a: a reopening requested for an open month) | none | BR-PER-003 | UC-PER-004 |
| `PER_CLOSE_WARNINGS` | 409 | No blocking check fails but a warning does, and the close was not confirmed with `confirmWarnings` (slice 13a) | `check` (the first failing warning's code), `holder`, `count`, `warnings` (how many fail) | BR-PER-008 | UC-PER-003 (E8) |
| `PER_DECEMBER_CLOSED` | 409 | December of the year is closed: the closing entry is dated 31 December and posts, or is voided, only while it is open; reopen it first (slice 22) | `year` | BR-JRN-022 | UC-PER-010 (E4), UC-PER-011, UC-JRN-006 (E5) |
| `PER_DOCUMENTS_PENDING` | 409 | A blocking close check fails, so the period cannot be closed by a person: from increment 7b-1 a document dated in the period waits for an outside party (a sale pending certification or with its cancellation pending), and since slice 13a any blocking check of BR-PER-008, asked of `ledger.api.PeriodCloseChecks` (the first failing one) | `holder` (`SALE`; `CASH_SESSION` since the fix round of 7d; `SUPPLIER_INVOICE` since slice 12c; since 13a also `BANK_ACCOUNT`, `BALANCE_CHECK`, and since 19a stage 5 `ASSET`), `count`, and since 13a `check` (the check's code: `SAL_SALES_FEL_WAITING`, `POS_CLOSES_IN_REVIEW`, `POS_SESSIONS_OPEN`, `TRE_RECONCILIATIONS_OPEN`, `JRN_BALANCE_DIFFERENCES`, `PUR_INVOICES_WAITING`, since 19a stage 5 `AST_DEPRECIATION_MISSING`; `UseCase-PER.md`, "The close checks") | BR-PER-005, BR-PER-008 | UC-PER-003 (E7, increment 7b-1; every blocking check since 13a) |
| `PER_PERIOD_FUTURE` | 409 | The period is a month the calendar has not reached (`FUTURE`): it can be neither closed nor asked to reopen (slice 13a) | none | BR-PER-006 | UC-PER-003 (E9), UC-PER-004 (E4) |
| `PER_REOPEN_NOT_PENDING` | 409 | The reopening request was decided already (slice 13a) | `status` (`APROBADA`, `RECHAZADA`) | BR-PER-009 | UC-PER-005, UC-PER-009 |
| `PER_REOPEN_PENDING` | 409 | The month already has a pending reopening request (slice 13a) | `requestId` | BR-PER-009 | UC-PER-004 (E5) |
| `PER_SYSTEM_ACCOUNT_MISSING` | 422 | The system role `YEAR_RESULT` names no account (slice 22; BR-COA-007) | `role` | BR-COA-007 | UC-PER-010 (E6) |
| `PER_YEAR_CLOSE_CHANGED` | 409 | The year's result lines are not those the request fingerprinted: the books changed since it; reject it and request again (slice 22) | `year` | BR-JRN-020 | UC-PER-011 (E6) |
| `PER_YEAR_CLOSE_CHECKS_FAILED` | 409 | A blocking check of December other than the missing closing itself fails (a sale waiting for the certifier, an open cash session, ...); settle it first (slice 22) | `failed` (the check codes) | BR-JRN-020, BR-PER-008 | UC-PER-010, UC-PER-011 (E7) |
| `PER_YEAR_CLOSE_EXISTS` | 409 | The year already has a closing entry requested or posted: one live closing per fiscal year (slice 22) | `closeId`, `status` | BR-JRN-020 | UC-PER-010 (E3) |
| `PER_YEAR_CLOSE_NOTHING` | 422 | The year has no result account at a balance, or no open December to close it in (slice 22) | `year` | BR-JRN-020 | UC-PER-010 (E5) |
| `PER_YEAR_CLOSE_STATUS_INVALID` | 409 | The closing is not in the state the action needs: approve and reject need `PENDIENTE`, void needs `CONTABILIZADO` (slice 22) | `status` | BR-JRN-020 | UC-PER-011 (E4), UC-PER-012 (E2), UC-JRN-006 (E3) |
| `PER_YEAR_EXISTS` | 409 | The fiscal year has already been opened | `year` | BR-PER-004 | UC-PER-002 |
| `PER_YEAR_NOT_ENDED` | 409 | The year has not ended: a closing is requested from 1 January of the next (slice 22) | `year` | BR-JRN-020 | UC-PER-010 (E2) |

### POS

The codes of UC-POS-001..014 (cash sessions; UC-POS-007..009 with the fix round of 2026-11-26, increment 7d, built 2026-11-26; UC-POS-010 and UC-POS-011, the corrections of a closed session's deposits, increment 10a-2, built 2026-11-27; module `sales`, package `sales.pos`), and `POS_SESSION_REQUIRED`, which UC-SAL-003 and UC-SAL-009 raise from 7d. Declared by `sales.pos` (`PosErrorCode`) since the build of 7d (2026-11-26); the five correction codes since the build of 10a-2 (2026-11-27); the four terminal codes since slice 15b stage 1 (2026-12-10, UC-POS-012..014, BR-POS-010; an unknown terminal at an opening is the field code `REFERENCE_NOT_FOUND` on `terminalId`); the three repayment codes since stage 5 (2026-12-11, UC-POS-017..020, BR-POS-014; an unknown cashier or session is the field code `REFERENCE_NOT_FOUND` on `cashierId` or `sessionId`; a repayment also answers `POS_SESSION_REQUIRED`, `SAL_SYSTEM_ACCOUNT_MISSING` (`CASH`, `CASH_SHORTAGE_RECEIVABLE`), `JRN_VOID_BY_AUTHOR` (`CASH_SHORTAGE_REPAYMENT`) and the ledger's codes of its posting, `line` 1 the cash account, 2 the cashier's receivable). A correction also answers `POS_DEPOSIT_STATUS_INVALID`, `SAL_SYSTEM_ACCOUNT_MISSING` (`CASH_DIFFERENCE`), `JRN_VOID_BY_AUTHOR` (`CASH_DEPOSIT_CORRECTION`), treasury's statement-line codes and `TRE_ENTRY_RECONCILED`, and the ledger's codes of its posting (`line` 1 the bank account whose statement shows it, 2 the other side). A session's deposit and close also answer the ledger's codes of their postings (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`; `line` 1 is the bank account of a deposit or the cash account of a close, 2 the other side), the generic field codes for an unknown or unusable branch, bank account or dimension, and `SAL_SYSTEM_ACCOUNT_MISSING` (`CASH`, `CASH_DIFFERENCE`).

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `POS_CONFIRMATION_SAME_PERSON` | 422 | Whoever recorded a deposit in transit, or its session's cashier, confirms it, or the confirmation's cashier voids it; another person does (slice 14e) | `role` (`DEPOSITOR`, on a confirmation only; `CASHIER`) | BR-POS-015 | UC-POS-021 (E4), UC-POS-022 (E4) |
| `POS_CONFIRMATION_SHORTAGE_REPAID` | 409 | The confirmation's shortage put on the cashier is already repaid: its void would leave the cashier owing less than zero (slice 14e) | `owed`, `shortage` (cents) | BR-POS-014, BR-POS-016 | UC-POS-022 (E6) |
| `POS_CONFIRMATION_STATUS_INVALID` | 409 | The deposit's confirmation is already voided (slice 14e) | `status` | BR-POS-015 | UC-POS-022 (E5) |
| `POS_CORRECTION_ABOVE_DEPOSIT` | 422 | A correction would leave the deposit crediting its own bank account less than zero (it moves or takes away more than the deposit still credits there), its overages would add up to more than its amount, or a correction's void would leave it below zero | `available` (cents: what the deposit still credits its bank account, or for an overage what may still be added), `amount` (cents), `kind` (`OTRA_CUENTA`, `FALTANTE`, `SOBRANTE`) | BR-POS-009 | UC-POS-010 (E8), UC-POS-011 (E7) |
| `POS_CORRECTION_SAME_PERSON` | 422 | The session's cashier cannot correct its deposits nor void their corrections, and whoever recorded a deposit cannot correct it; another person does | `role` (`CASHIER`, `DEPOSIT_AUTHOR`: the deposit's author, on a correction's record only) | BR-POS-009 | UC-POS-010 (E5), UC-POS-011 (E5) |
| `POS_CORRECTION_STATUS_INVALID` | 409 | The deposit correction is already voided | `status` | BR-POS-009 | UC-POS-011 (E6) |
| `POS_DEPOSIT_ABOVE_EXPECTED` | 422 | A deposit is above the session's document cash now (its cash sales and cash receipts less its deposits: the expected cash without the float, since the fix round of 7d), or, on a closed session, above what remains to deposit (the count above the float less the deposits since the close) | `available`, `amount` (cents; `available` replaced `expected` in the fix round of 2026-11-26) | BR-POS-002 | UC-POS-004 |
| `POS_DEPOSIT_CONFIRMED` | 409 | The deposit is confirmed: its confirmation is voided first (slice 14e) | none | BR-POS-015 | UC-POS-006 |
| `POS_DEPOSIT_HAS_CORRECTIONS` | 409 | The deposit has live corrections: it is not voided (a deposit made after the close) nor corrected for its amount from a statement line until they are voided | `count` | BR-POS-002, BR-POS-009 | UC-POS-006 (E11), UC-POS-010 (E11) |
| `POS_DEPOSIT_IN_TRANSIT` | 409 | The deposit is in transit (made from slice 14e on): it is confirmed, not corrected | none | BR-POS-009, BR-POS-015 | UC-POS-010 (E7) |
| `POS_DEPOSIT_NOT_IN_TRANSIT` | 409 | The deposit is not in transit: already confirmed, voided, or made before slice 14e (corrected instead) | `status` | BR-POS-015 | UC-POS-021 (E5) |
| `POS_DEPOSIT_STATUS_INVALID` | 409 | The deposit is already voided (a void, or a correction, 10a-2) | `status` | BR-POS-002, BR-POS-009 | UC-POS-006; UC-POS-010 (E7) |
| `POS_EXPECTED_CHANGED` | 409 | The expected cash the close sent is not the session's now (a sale, receipt or void since the screen was read): count again | `expected` (cents) | BR-POS-006 | UC-POS-005 |
| `POS_REPAYMENT_ABOVE_OWED` | 422 | A shortage repayment is above what the cashier owes now: the shortages a reviewer put on the cashier less the cashier's live repayments, read under the cashier's lock (0 included) (slice 15b stage 5) | `owed`, `amount` (cents) | BR-POS-014 | UC-POS-017 (E5) |
| `POS_REPAYMENT_SAME_PERSON` | 422 | The cashier who owes the shortage records or voids their own repayment; another person does (slice 15b stage 5) | `role` (`DEBTOR`) | BR-POS-014 | UC-POS-017 (E4), UC-POS-019 (E3) |
| `POS_REPAYMENT_STATUS_INVALID` | 409 | The shortage repayment is already voided (slice 15b stage 5) | `status` | BR-POS-014 | UC-POS-019 (E4) |
| `POS_REVIEW_SAME_PERSON` | 422 | The person opened or counted the session in review, so cannot confirm or reject its close; another person does (fix round of 7d, 2026-11-26) | `role` (`CASHIER`, `COUNTER`) | BR-POS-007, BR-POS-008 | UC-POS-007 |
| `POS_SALES_PENDING_CERTIFICATION` | 409 | A sale the session counts is still pending certification, or its cancellation is pending (since the fix round of 7d), so the session cannot be closed yet | `count` | BR-POS-006, BR-SAL-011 | UC-POS-005 |
| `POS_SESSION_ALREADY_OPEN` | 409 | The person already has an open cash session at the branch (until slice 15b also one whose close waits for review; D1, 2026-12-10), at an opening or at a review's rejection that would reopen another of theirs there | `session` (its number), `sessionId`, `status` (`ABIERTA`) | BR-POS-001, BR-POS-007 | UC-POS-003, UC-POS-007 (E10, slice 15b) |
| `POS_SESSION_NOT_CLOSED` | 409 | The cash session is not closed: its deposits are voided while it is open (UC-POS-006) and wait while its close is in review | `status` (`ABIERTA`, `EN_REVISION`) | BR-POS-009, BR-POS-015 | UC-POS-010 (E6), UC-POS-021 (E6: in review only) |
| `POS_SESSION_NOT_IN_REVIEW` | 409 | The session's close does not wait for review: it is open or closed (fix round of 7d, 2026-11-26) | `status` | BR-POS-007 | UC-POS-007 |
| `POS_SESSION_NOT_OPEN` | 409 | The cash session is closed, or its close waits for review | `status` (`CERRADA`, `EN_REVISION`) | BR-POS-001, BR-POS-002, BR-POS-007 | UC-POS-004, UC-POS-005, UC-POS-006 |
| `POS_SESSION_NOT_OWN` | 403 | Only the session's cashier deposits from it or closes it, but a supervisor's close of an orphaned session (answered to who may read the session; others get `404`) | `cashier` (name) | BR-POS-001, BR-POS-008 | UC-POS-004, UC-POS-005 |
| `POS_SESSION_REQUIRED` | 409 | A cash sale in Caja or by card, a cash receipt, or (T-PRICE stage 5) a credit sale to a SOCIO needs its author's open cash session at the branch it names (a session in review is not open) | `branch` (code) | BR-POS-004 | UC-SAL-003, UC-SAL-009 (from 7d) |
| `POS_TERMINAL_BUSY` | 409 | An open session already holds the terminal: at an opening on it, or at a review's rejection that would reopen a session on it (slice 15b) | `terminal` (code), `session` (number) | BR-POS-010 | UC-POS-003 (E8), UC-POS-007 (E10) |
| `POS_TERMINAL_CODE_TAKEN` | 409 | Another terminal of the branch has the code (slice 15b) | `code`, `branch` (code) | BR-POS-010 | UC-POS-013 (E5) |
| `POS_TERMINAL_IN_USE` | 409 | The terminal is not deactivated while a session open or waiting for review holds it (slice 15b) | `session` (number), `sessionId` | BR-POS-010 | UC-POS-014 (E5) |
| `POS_TERMINAL_UNAVAILABLE` | 422 | The terminal named at an opening is inactive or belongs to another branch (slice 15b) | `reason` (`INACTIVE`, `OTHER_BRANCH`) | BR-POS-010 | UC-POS-003 (E7) |

### PRL

The codes of payroll (slice 20, module `payroll`, enum `PrlErrorCode`), declared as each stage builds them: 20a the labour files and the legal parameters (UC-PRL-001..007, 009, 041), 20b a guard's post (UC-PRL-008), 20c the periods, their attendance and novedades and their validation (UC-PRL-010..016, 047), 20d the run (UC-PRL-017..025).

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `PRL_APPROVER_IS_VALIDATOR` | 403 | The approver of a run validated its period's novedades: three people act on a run | none | BR-PRL-030 | UC-PRL-022 (E4) |
| `PRL_ATTENDANCE_ROW_INVALID` | 422 | Rows of an attendance file, or a correction, cannot be taken; nothing is written | `rows` (list of `{row, issue}`, `issue` one of `UNKNOWN_EMPLOYEE`, `UNKNOWN_POST`, `NOT_ASSIGNED`, `DUPLICATE`, `HOURS_OUT_OF_RANGE`, `OUT_OF_PERIOD`) | BR-PRL-022 | UC-PRL-011 (E4), UC-PRL-013 (E4) |
| `PRL_BANK_NOT_VERIFIED` | 422 | Employees of the run have no verified bank details (the partner's flag, which a change of the details clears): at the payment, and again at the bank file of a paid run (slice 20e) | `employees` (their codes, at most 100) | BR-PRL-033 | UC-PRL-026 (E4), UC-PRL-027 (E3) |
| `PRL_BENEFIT_EMPLOYEE_INVALID` | 409 | A chosen employee cannot be paid the half of an aguinaldo: already paid (`ALREADY_PAID`), the second half without a live first half of the year (`NO_FIRST_HALF`), or nothing left to pay (`NOTHING_DUE`) (slice 20h) | `employee` (its id), `code` (its employee code), `reason` | BR-PRL-036 | UC-PRL-017 (E9) |
| `PRL_BENEFIT_HALF_IN_USE` | 409 | A first half of an aguinaldo is not voided while a live second half of its year pays one of its employees (slice 20h) | `run` (the second half's id) | BR-PRL-036 | UC-PRL-025 (E4) |
| `PRL_BENEFIT_PERIOD_INVALID` | 422 | The period of an `AGUINALDO` run does not end on 30 November, or of a `BONO14` run on 30 June (the period that closes the benefit's year; slice 20h, provisional) | `expected` (`MM-DD`) | BR-PRL-036 | UC-PRL-017 (E8) |
| `PRL_CONTRIBUTION_EXISTS` | 409 | A live payment of the kind and month exists | `payment` (its number) | BR-PRL-035 | UC-PRL-030 (E4; built, slice 20g) |
| `PRL_CONTRIBUTION_NOTHING_DUE` | 422 | The month's approved runs owe nothing of the kind | none | BR-PRL-035 | UC-PRL-030 (E3; built, slice 20g) |
| `PRL_CONTRIBUTION_STATUS_INVALID` | 409 | The contribution payment is not `PAGADO`, so it is not voided again | `status` | BR-PRL-035 | UC-PRL-032 (built, slice 20g) |
| `PRL_DEDUCTION_CHANGED` | 409 | A store deduction due at approval differs from the run's; the preparer recomputes | `employees` (their codes) | BR-PRL-034 | UC-PRL-022 (E6) |
| `PRL_EMPLOYEE_FILE_EXISTS` | 409 | The employee already has a labour file, or another file has the employee code | `field` (`employeeId` or `employeeCode`) | BR-PRL-019 | UC-PRL-003 (E4) |
| `PRL_EMPLOYEE_NOT_ACTIVE` | 409 | The employee is not `ACTIVO` (opening a file), or the labour file is `BAJA` (a change, a salary, a termination, an assignment) | `status` | BR-PRL-019 | UC-PRL-003 (E3), UC-PRL-006 (E3), UC-PRL-007 (E3), UC-PRL-008 (E3), UC-PRL-009 (E3) |
| `PRL_ENTRY_TOO_LARGE` | 422 | The run's entry would hold more lines than an entry may (500: one per role, branch, cost centre, business line and project); a payment's entry holds a line per branch, cost centre and business line the run's lines carry, and the bank's | `lines`, `maximum` | BR-PRL-031, BR-JRN-001 | UC-PRL-022 (E7), UC-PRL-026 |
| `PRL_LEGAL_PARAMETER_MISSING` | 422 | No legal parameter of the key is in force on the date: nothing is guessed, platform staff load the row | `key`, `date` (ISO) | BR-PRL-038, ADR-0012 | UC-PRL-003 (E5), UC-PRL-006 (E5), UC-PRL-007 (E5), UC-PRL-017 (E6), UC-PRL-020 |
| `PRL_NOVELTIES_IN_USE` | 409 | The period's novedades are in use: a live run of the period past `BORRADOR`, or a live pre-invoice over its hours | `reason` (`RUN`, `BILL`) | BR-PRL-023 | UC-PRL-016 (E4) |
| `PRL_NOVELTIES_NOT_VALIDATED` | 409 | A run is prepared only on a `VALIDADO` period | `status` | BR-PRL-030 | UC-PRL-017 (E4) |
| `PRL_PERIOD_STATUS_INVALID` | 409 | The action is not allowed in the period's novelty status (a `VALIDADO` period is frozen) | `status` | BR-PRL-023 | UC-PRL-011 (E3), UC-PRL-013 (E3), UC-PRL-014 (E3), UC-PRL-015 (E3), UC-PRL-016 (E3) |
| `PRL_POST_NOT_IN_FORCE` | 422 | The contract line is not a `PUESTO` in force on the date, of an `INSTITUCIONAL` customer's contract | none | BR-PRL-022 | UC-PRL-008 (E4) |
| `PRL_PREPARER_IS_VALIDATOR` | 403 | The preparer of a run validated its period's novedades | none | BR-PRL-030 | UC-PRL-017 (E5), UC-PRL-020 |
| `PRL_RUN_CONTRIBUTIONS_PAID` | 409 | A live contribution payment covers the run's month for a kind the run has concepts of: its approval or void waits for the payment's void | `payment` (its number), `kind` | BR-PRL-035 | UC-PRL-020, UC-PRL-024 (slice 20g) |
| `PRL_RUN_EMPTY` | 422 | The period has no labour file to pay (or, in a recomputation, none is left); also a run whose net is 0, which has nothing to pay (UC-PRL-026) | none | BR-PRL-024, BR-PRL-033 | UC-PRL-017 (E6), UC-PRL-020, UC-PRL-026 (E5) |
| `PRL_RUN_EXISTS` | 409 | A live `ORDINARIA` run of the period and frequency exists | `run` (its id) | BR-PRL-030 | UC-PRL-017 (E3) |
| `PRL_RUN_PAID` | 409 | The run is paid; a correction is a `COMPLEMENTARIA` run | none | BR-PRL-032 | UC-PRL-025 (E3) |
| `PRL_RUN_STATUS_INVALID` | 409 | The action is not allowed in the run's status | `status` | BR-PRL-030 | UC-PRL-020..029 |
| `PRL_SALARY_BELOW_MINIMUM` | 422 | The monthly salary is below the minimum wage of the file's work centre and activity in force on its date | `minimum` (cents), `key` | BR-PRL-020, BR-PRL-017 | UC-PRL-003 (E6), UC-PRL-006 (E6), UC-PRL-007 (E4) |
| `PRL_SYSTEM_ACCOUNT_MISSING` | 422 | A system role the run's entry posts to names no account (`SALARIES_PAYABLE` too, at its payment) | `role` | BR-TRE-005, BR-PRL-031 | UC-PRL-022 (E5), UC-PRL-026 |
| `PRL_VALIDATOR_IS_CONTRIBUTOR` | 403 | The validator imported, corrected or recorded something of the period | none | BR-PRL-023 | UC-PRL-015 (E4) |

### PUR

The codes of the use cases UC-PUR-001..009 (purchase orders, increment 6b); UC-PUR-010 (increment 6c-1) adds none. A body that names a supplier that is not `ACTIVO`, or an inactive branch, cost centre or product, answers the field code `REFERENCE_INACTIVE` (UC-PUR-003, UC-PUR-004); the two codes below of the same meaning are for the bodyless submission and steps.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `PUR_DUCA_EXISTS` | 409 | The file already has a live DUCA, or the DUCA number is a live one's of the company | `reason` (`FILE`, `NUMBER`), `file` | BR-PUR-017 | UC-PUR-024 |
| `PUR_DUCA_IN_USE` | 409 | The DUCA's void is refused while a live invoice of its file bills merchandise at the rate it fixed | `invoice`, `duca` | BR-PUR-017 | UC-PUR-025 |
| `PUR_DUCA_PAID` | 409 | A payment to SAT of kind `DUCA`, pending or posted, holds the DUCA: it is not voided, and a second payment of it is refused | `duca`, `payment` | BR-PUR-017 | UC-PUR-025, UC-PAY-020 |
| `PUR_DUCA_STATUS_INVALID` | 409 | The DUCA is not `CONTABILIZADA` | `status` | BR-PUR-017 | UC-PUR-025 |
| `PUR_IMPORT_ADVANCE_ATTACHED` | 409 | The advance is already attached to a file | `advance` | BR-PUR-021 | UC-PUR-026 |
| `PUR_IMPORT_CHECKS_FAILED` | 422 | The close is refused while a check of the control panel fails, at the request and again at the approval | `file`, `failed` (a list of check codes: `DOCUMENTS_WAITING`, `ADVANCES_OPEN`, `DOCUMENT_EVIDENCE`, `MERCHANDISE`, `DUCA_MISSING`, `RUBROS_UNREVIEWED`, `COST_OR_DATE`, `INVENTORY_ACCOUNT`) | BR-PUR-018 | UC-PUR-027, UC-PUR-028 |
| `PUR_IMPORT_CLOSE_CHANGED` | 409 | What the control read at the request changed before the approval | `file` | BR-PUR-018 | UC-PUR-028 |
| `PUR_IMPORT_NOT_EMPTY` | 409 | The file has a DUCA, a live invoice or an attached advance, so it is not cancelled and its lines do not change | `file` | BR-PUR-015 | UC-PUR-023 |
| `PUR_IMPORT_RATE_MISSING` | 422 | No stored rate of US dollars for the DUCA's date or the 7 days before it, or merchandise recorded before the file's DUCA fixes its rate | `date` or `file` | BR-PUR-017, BR-PUR-022 | UC-PUR-024, UC-PAY-003 |
| `PUR_IMPORT_STATUS_INVALID` | 409 | The action is not allowed in the import file's status | `status`, `file` | BR-PUR-015 | UC-PUR-023..026, UC-PAY-003 |
| `PUR_NOT_DRAFT_CREATOR` | 403 | Only the person who created a draft purchase order may change, submit or cancel it; only the person who proposed a revision may withdraw it | none | BR-PUR-002; BR-PUR-010 for a revision | UC-PUR-004, UC-PUR-005, UC-PUR-009, UC-PUR-015 |
| `PUR_ORDER_HAS_WAITING_INVOICE` | 409 | A supplier invoice billing the order waits for its authorisation, so the order cannot be cancelled | `invoice` (its number) | BR-PUR-002 | UC-PUR-009 |
| `PUR_ORDER_STATUS_INVALID` | 409 | The action is not allowed in the purchase order's status | `status` | BR-PUR-002; BR-PUR-010 for a revision | UC-PUR-004..009, UC-PUR-011 |
| `PUR_QUOTE_REFERENCE_REQUIRED` | 422 | The order's total is above the quote threshold and it has no quote reference | `threshold`, `total` (cents) | BR-PUR-003 | UC-PUR-005 |
| `PUR_REFERENCE_INACTIVE` | 422 | The draft's branch, cost centre or a line's product was made inactive since it was saved | `fields` (paths of the draft's body: `branchId`, `costCenterId`, `lines[n].productId`) | BR-PUR-006 | UC-PUR-005 |
| `PUR_REVISION_BELOW_BILLED` | 422 | A changed line's quantity is below what the posted invoices of the order already bill on it | `line` (its number), `posted` (base thousandths) | BR-PUR-010 | UC-PUR-011 |
| `PUR_REVISION_NOT_ALLOWED` | 422 | The invoice named is not one of the order's whose difference was rejected (`DIFERENCIA_RECHAZADA`), so no revision may be proposed | none | BR-PUR-010 | UC-PUR-011 |
| `PUR_REVISION_PENDING` | 409 | A revision of the order already waits for its approval: a second one is not proposed, and the order is not cancelled | `revision` (its number) | BR-PUR-010 | UC-PUR-009 (E6), UC-PUR-011 |
| `PUR_REVISION_STATUS_INVALID` | 409 | The action is not allowed in the revision's status (its review, authorisation, rejection or withdrawal) | `status` | BR-PUR-010 | UC-PUR-012..015 |
| `PUR_SUPPLIER_NOT_ACTIVE` | 422 | The order's supplier is not `ACTIVO` | `supplier` (code), `status` | BR-PUR-007 | UC-PUR-005..007 |

### REP

The codes of the budget (slice 18c, the user's approved 18c list, 2026-12-08; module `reporting`, package `reporting.rep`). The books and statements raise `FIN_` codes; the dashboards none.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` | 422 | A new budget line names an account the budget may not carry | `accountId`, `reason` (`NOT_POSTING`, `NOT_BUDGETABLE`, `INACTIVE`) | BR-REP-014, BR-COA-004 | UC-REP-013 |
| `REP_BUDGET_CELL_DUPLICATE` | 422 | Two lines of one request name the same cell: account, cost centre and business line (an empty one equals another empty one) | `accountId`, `costCenterId`, `businessLineId` (each may be absent) | BR-REP-014 | UC-REP-013 |
| `REP_BUDGET_DIMENSION_INVALID` | 422 | A new budget line names a cost centre or a business line that does not exist or is inactive | `field` (`costCenterId`, `businessLineId`), `reason` (`NOT_FOUND`, `INACTIVE`) | BR-REP-014, BR-DIM-003 | UC-REP-013 |
| `REP_BUDGET_EMPTY` | 422 | A draft with no line cannot be submitted | none | BR-REP-015 | UC-REP-014 |
| `REP_BUDGET_MONTHS_MISMATCH` | 422 | A line's twelve months do not add up to the annual amount sent with them | `accountId`, `annual`, `sum` (cents) | BR-REP-014 | UC-REP-013 |
| `REP_BUDGET_NOT_DRAFT_CREATOR` | 403 | Only the draft's creator changes, submits or discards it (a discard also by a holder of `budget.approve`) | none | BR-REP-016 | UC-REP-013, UC-REP-014, UC-REP-023 |
| `REP_BUDGET_PAST_MONTH_CHANGED` | 422 | A modification changes the amount in force of a month whose period is closed | `accountId`, `month` (1..12) | BR-REP-018 | UC-REP-013, UC-REP-014, UC-REP-015 |
| `REP_BUDGET_STATUS_INVALID` | 409 | The version's status does not allow the action | `status` | BR-REP-015 | UC-REP-013, UC-REP-014, UC-REP-015, UC-REP-023, UC-REP-024 |
| `REP_BUDGET_TOO_MANY_LINES` | 422 | A version would carry more than 2 000 cells | `max` (2000) | BR-REP-014 | UC-REP-013 |
| `REP_BUDGET_VERSION_OPEN` | 409 | The year already has a version in the works (a draft or one in approval) | `versionId` | BR-REP-015 | UC-REP-012 |
| `REP_BUDGET_YEAR_INVALID` | 422 | The year is outside the current fiscal year -3 to +5 | `year`, `min`, `max` | BR-REP-015 | UC-REP-012, UC-REP-013, UC-REP-014, UC-REP-015, UC-REP-030 |

### SAL

The codes of UC-SAL-001..005 (sale invoices, increment 7b-1, designed 2026-11-24, backend built 2026-11-25; module `sales`, package `sales.sal`) and UC-SAL-006..010 (receivables and receipts, increment 7b-2, designed 2026-11-25, backend built 2026-11-25; package `sales.rec`, the codes in the module's one enum) and UC-SAL-011..012 (returned cheques, increment 10a-2, designed 2026-11-27, backend built 2026-11-27 with stage 2, web the same day; package `sales.rec`). A return also answers `SAL_RECEIPT_STATUS_INVALID`, its void `SAL_RECEIPT_ABOVE_BALANCE` and `SAL_SALE_NOT_COLLECTABLE` (the receipt applies again), `JRN_VOID_BY_AUTHOR` (`RECEIPT_RETURN`), treasury's statement-line codes and `TRE_ENTRY_RECONCILED`, and the ledger's codes of its posting (`line` 1 the bank's ledger account; the copied debits are exempt, BR-JRN-016). A receipt answers the generic field codes for an unknown or unusable customer, sale or bank account, the ledger's codes of its posting (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`; `line` 1 is the cash or bank account, n + 1 the sale of application n) and `SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH` (since slice 14f also `VAT_WITHHELD_RECEIVED`, a withholding's line 2, which shifts the sales' lines to n + 2). A body that names an unknown, inactive or unusable customer, branch, dimension, product or bank account answers the generic field codes (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`); the customer's own state is checked under its lock and answers the codes below. A sale also answers the ledger's codes of the postings it makes (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`) and the inventory's `INV_INSUFFICIENT_STOCK` and `INV_MOVEMENT_BEFORE_LAST`; the sales book answers `FIN_EXPORT_TOO_LARGE` (`reporting`).

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `SAL_ADVANCE_ABOVE_BALANCE` | 422 | A sale applies more of a customer's advance than its open balance (its total less its live applications and its authorised credit notes) (slice 14f; credit notes since 15d stage 5) | `line` (1-based, the application), `advance` (its number), `available` (cents) | BR-SAL-034 | UC-SAL-003 (E29) |
| `SAL_ADVANCE_APPLIED` | 409 | An advance a live sale applies is not voided; that sale's void frees it (slice 14f) | `sales` (the applying sales' numbers) | BR-SAL-033, BR-SAL-034 | UC-SAL-004 (E19) |
| `SAL_ADVANCE_NOT_APPLICABLE` | 422 | The advance cannot be applied to this sale (slice 14f) | `reason` (`OTHER_CUSTOMER`, `NOT_CERTIFIED`, `LATER_DATE`, or `ADVANCE_SALE` when the sale is itself an advance); `line` (1-based) and `advance` (its number) but for `ADVANCE_SALE` | BR-SAL-033, BR-SAL-034 | UC-SAL-003 (E30) |
| `SAL_CERTIFIER_NOT_CONFIGURED` | 503 | No FEL certifier is configured, so no sale can be issued or voided; the simulated certifier is never used in its place | none | BR-INT-006 | UC-SAL-003, UC-SAL-004 |
| `SAL_CONTRACT_NOT_IN_FORCE` | 422 | The contract is not the customer's `INSTITUCIONAL` contract in force on the sale's date, or a line names a line of another contract | `contract` (its reference), `line` (1-based, for a line) | BR-BIL-012 | UC-SAL-003 (E28) |
| `SAL_COSIGNATURE_INVALID` | 422 | A co-signature the sale names was already used, has expired (5 minutes) or was given for other values (another purpose, product, quantity, price, customer, branch, subtotal or discount); a proof of another user or none at all answers `VALIDATION_FAILED` `REFERENCE_NOT_FOUND` on its field instead | `reason` (`USED`, `EXPIRED`, `MISMATCH`), and `lineNo` or `field` (`discount`) | BR-SAL-023, BR-AUTH-011 | UC-SAL-003 (slice 12d) |
| `SAL_CREDIT_LIMIT_EXCEEDED` | 422 | The customer's receivables balance plus the sale's total is above its credit limit | `limit`, `balance`, `total` (cents) | BR-SAL-004 | UC-SAL-003; UC-BIL-010 (E7, a pre-invoice's result, 21b designed) |
| `SAL_CREDIT_NOT_ALLOWED` | 422 | A credit sale to a customer without credit enabled (the consumer final among them) | `customer` (code), `reason` (`SEGMENT`: the segment buys on cash only, BR-CLI-013; `NO_CREDIT`: credit off; T-AR) | BR-SAL-004 | UC-SAL-003 |
| `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` | 422 | The customer's own receivables, sales or IVA debit account that the sale would post to is not allowed by BR-CLI-012, so it must be corrected on the customer | `field` (`receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`), `account` (code) | BR-CLI-012, BR-SAL-014 | UC-SAL-003 |
| `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` | 422 | An abono's application is above its target's open balance (a credit sale's or a cargo's), read under the targets' locks at the request and again at the approval (slice 15c) | `line` (1-based), `document` (its number), `balance`, `amount` (cents) | BR-SAL-036 | UC-SAL-029 (E6), UC-SAL-030 (E5) |
| `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` | 422 | A customer note's counter account is not allowed: not a posting account, inactive, named by a system role, a bank account's ledger account, in the receivables' group, an item's account, or missing a dimension it requires (slice 15c) | `reason` (`NOT_POSTING`, `INACTIVE`, `SYSTEM_ROLE`, `BANK`, `SUBLEDGER`, `ITEM`, `REQUIRED_DIMENSION`), `dimension` (`COST_CENTER`, `BUSINESS_LINE`, `PROJECT`, for the last) | BR-SAL-036 | UC-SAL-029 (E4), UC-SAL-030 (E7) |
| `SAL_CUSTOMER_NOTE_APPLIED` | 409 | A posted receipt or abono applies to the cargo, so it cannot be voided until those are voided (slice 15c) | `collected`, `amount` (cents) | BR-SAL-036 | UC-SAL-033 (E5) |
| `SAL_CUSTOMER_NOTE_FEE_HELD` | 409 | A live customer note (the returned cheque's fee, pending or posted) names the bank movement or the receipt return, so it is not voided until the note is withdrawn or voided (slice 15c) | `note`, `status` | BR-SAL-037 | UC-SAL-012 (E13), UC-TRE-008 (E10) |
| `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` | 422 | A note to the consumer final could never be collected (slice 15c) | none | BR-CLI-007, BR-SAL-036 | UC-SAL-029 (E3) |
| `SAL_CUSTOMER_NOTE_STATUS_INVALID` | 409 | Not allowed in the note's state; also a receipt or an abono that names a cargo that is not posted (slice 15c) | `status`; `line` (1-based) and `note` (its number) for a target | BR-SAL-036 | UC-SAL-030..033; UC-SAL-009 (E19); UC-SAL-012 |
| `SAL_CUSTOMER_NOT_ACTIVE` | 422 | The sale's customer is not `ACTIVO` | `customer` (code), `status` | BR-CLI-001 | UC-SAL-003 |
| `SAL_EXEMPTION_EXPIRED` | 422 | The customer is exempt from IVA and its exemption's validity ended before the sale's date | `validUntil` (ISO date) | BR-SAL-007 | UC-SAL-003 |
| `SAL_FEE_MOVEMENT_INVALID` | 422 | The bank movement a returned cheque's fee is charged from is not usable: of another bank account than the cheque's, not a bank debit note, voided, or already taken by a live note; at approval also its return voided or the movement changed since (slice 15c) | `reason` (`OTHER_BANK`, `NOT_DEBIT`, `VOIDED`, `TAKEN`, `RETURN_VOIDED`, `CHANGED`) | BR-SAL-037 | UC-SAL-029 (A1, E8), UC-SAL-030 (E10) |
| `SAL_FEL_CANCEL_REFUSED` | 422 | The certifier refused to cancel the sale's DTE; the sale stays certified | `felCode` (the certifier's code) | BR-SAL-001, BR-SAL-012 | UC-SAL-004 |
| `SAL_FEL_ISSUER_INCOMPLETE` | 409 | With a real FEL certifier configured, the company has no profile or the sale's branch no active establishment, so the DTE cannot name its issuer; nothing is saved | `missing` (list of `ISSUER`, `ESTABLISHMENT`) | BR-INT-013, BR-ORG-003 | UC-SAL-003 |
| `SAL_FEL_PENDING` | 409 | The sale is still pending certification and the certifier holds no DTE for it yet, so it cannot be voided | none | BR-SAL-012 | UC-SAL-004 |
| `SAL_FINAL_CONSUMER_LIMIT` | 422 | A sale to the consumer final (`CF`) at or above the limit in force on its date | `limit`, `total` (cents) | BR-TAX-004 | UC-SAL-003 |
| `SAL_HAS_COLLECTIONS` | 409 | Collections are applied to the sale (its balance is below its total), so it cannot be voided until they are voided; from 7b-2 a posted receipt | `balance`, `total` (cents) | BR-SAL-009, BR-SAL-041 | UC-SAL-004 (designed with 7b-1, live with 7b-2), UC-SAL-041 E8 (a debit note with a receipt applied) |
| `SAL_HAS_NOTES` | 409 | A note stands on the sale (authorised, or cancelled with its returned goods kept in stock), so the sale cannot be voided | `notes` (the notes' numbers) | BR-SAL-043 | UC-SAL-004 (E20) |
| `SAL_LIST_PRICE_CHANGED` | 409 | A line's list price at the branch moved since its co-signature; the supervisor co-signs again | `lineNo`, `listPrice` (cents, the price now) | BR-SAL-023, BR-INV-024 | UC-SAL-003 (slice 12d) |
| `SAL_MIXED_SUM_MISMATCH` | 422 | A mixed sale's cash and card parts do not add up exactly to the sale's total (its segment discount taken) | `total`, `cashAmount`, `cardAmount` (cents) | BR-POS-012 | UC-SAL-003 (E27; slice 15b stage 3) |
| `SAL_PAYROLL_PLAN_INVALID` | 422 | An instalment plan below 5 or above 24 periods, shortened below what is due, or starting before the first period that ends after the sale | `min`, `max` | BR-PRL-034, BR-PRL-014 | UC-SAL-048 (E3) |
| `SAL_PRICE_COSIGNATURE_REQUIRED` | 422 | A line priced off its list price (up or down, goods or service), or a manual discount, names no supervisor's co-signature | `lineNo` and `listPrice` (cents), or `field` (`discount`) | BR-SAL-023 | UC-SAL-003 (slice 12d; a sale converted from a quote too, A13, slice 15a) |
| `SAL_QUOTE_CUSTOMER_MISMATCH` | 422 | A sale converts a quote made for another customer | `customer` (the quote's customer code) | BR-SAL-031 | UC-SAL-003 |
| `SAL_QUOTE_STATUS_INVALID` | 409 | The action is not allowed in the quote's state: it is cancelled, or a live sale converted it | `status` (`ANULADA`, `CONVERTIDA`), `sale` (the live sale's number, when converted) | BR-SAL-030, BR-SAL-031 | UC-SAL-003, UC-SAL-023, UC-SAL-024 |
| `SAL_RECEIPT_ABOVE_BALANCE` | 422 | A receipt's application to a sale is above the sale's open balance (its total less its posted receipts); since 10a-2, also when a returned cheque's receipt would apply again above it at its return's void | `line` (1-based), `sale` (its number), `balance`, `amount` (cents) | BR-SAL-017, BR-SAL-022 | UC-SAL-009; UC-SAL-012 (E7, 10a-2, built 2026-11-27) |
| `SAL_RECEIPT_STATUS_INVALID` | 409 | The action is not allowed in the receipt's status (it is already voided; since 10a-2: its cheque was returned, so it is neither voided nor returned again, or it was not, so there is no return to void) | `status` (`ANULADO`; since 10a-2 `DEVUELTO`, `CONTABILIZADO`) | BR-SAL-020, BR-SAL-022 | UC-SAL-010; UC-SAL-011 (E5), UC-SAL-012 (E4), 10a-2, built 2026-11-27 |
| `SAL_RECEIPT_UNAPPLIED` | 422 | A receipt's amount differs from the sum of its applications: nothing may be left unapplied (no advance) nor applied above what was received; since slice 14f the amount plus the IVA withheld equals that sum | `amount`, `applied`, `vatWithheld` (cents) | BR-SAL-017 | UC-SAL-009 |
| `SAL_RETURN_NOT_CHEQUE` | 422 | Only a receipt received by cheque (`CHEQUE`) is returned by the bank; another form's mistake is a receipt's void | `form` | BR-SAL-018, BR-SAL-022 | UC-SAL-011 (E4; 10a-2, backend built 2026-11-27) |
| `SAL_SALE_HAS_PAYROLL_DEDUCTION` | 409 | The sale has a live payroll deduction, so it is not voided | none | BR-PRL-034 | UC-SAL-004 (E18) |
| `SAL_SALE_NOTE_ABOVE_SALE` | 422 | A credit note is above what the sale, or a line of it, still carries after the earlier live notes (slice 15d) | `available` (cents), `line` | BR-SAL-044 | UC-SAL-036 (E6), UC-SAL-038 |
| `SAL_SALE_NOTE_ANNULMENT_TOTAL` | 422 | A total annulment is for the sale's whole open total and takes no lines (slice 15d) | `open` (cents) | BR-SAL-044 | UC-SAL-036 (E7) |
| `SAL_SALE_NOTE_NOT_ALLOWED` | 409 | No note on this sale: an asset sale, a consumer final's debit note, a sale that applied advances, a debit note on an advance, a rejected, annulled or uncertified sale (slice 15d) | `reason`: `ASSET_SALE`, `FINAL_CONSUMER`, `ADVANCE`, `REJECTED`, `ANNULLED`, `NOT_CERTIFIED` | BR-SAL-002, BR-SAL-041, BR-SAL-044 | UC-SAL-036 (E4), UC-SAL-037 |
| `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` | 422 | The refund form is not allowed: `SALDO` on a cash sale, `EFECTIVO` or `BANCO` on a credit sale, above the open balance or the cash the sale brought in, a cash note without its co-signature or from a queue (slice 15d) | `reason`: `NOT_CREDIT`, `NOT_PAID`, `ABOVE_BALANCE`, `NOT_CASH_SALE`, `CASH_NEEDS_COSIGN`, `ABOVE_CASH`, `FORM_FIELDS`, `CASH_AT_THE_TILL`; `available` (cents) | BR-SAL-040 | UC-SAL-036 (E8), UC-SAL-038 (E6) |
| `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` | 422 | A returned quantity is above what the line sold less the earlier live notes' (slice 15d, built in stage 3) | `line`, `available` (thousandths), `index` | BR-SAL-039 | UC-SAL-036 (E9) |
| `SAL_SALE_NOTE_STATUS_INVALID` | 409 | The note's state does not allow it (slice 15d) | `status` | BR-SAL-002, BR-SAL-043 | UC-SAL-038..041 |
| `SAL_SALE_NOTE_WINDOW_CLOSED` | 409 | The note's date is more than 60 days after its sale's (slice 15d) | `deadline` (ISO date) | BR-TAX-003, BR-SAL-002 | UC-SAL-036 (E5) |
| `SAL_SALE_NOT_COLLECTABLE` | 409 | A sale a receipt names is not a live certified sale: pending certification, with its void pending, or annulled; since 10a-2, also a sale a returned cheque's receipt would apply to again at its return's void | `line` (1-based), `sale` (its number), `status`, `felStatus` | BR-SAL-011, BR-SAL-017, BR-SAL-022 | UC-SAL-009; UC-SAL-012 (E8, 10a-2, built 2026-11-27) |
| `SAL_STATUS_INVALID` | 409 | The action is not allowed in the sale's state (it is annulled, or its void is already pending) | `status`, `felStatus` | BR-SAL-010 | UC-SAL-004; UC-SAL-048 (E4, 20f designed) |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | A system role the posting of a sale, a receipt, or (from 7d) a cash session's deposit or close, or (from 10a-2) a deposit correction, needs names no account | `role` (`RECEIVABLES`, `CASH`, `SALES`, `VAT_DEBIT`, `COST_OF_SALES`, `INVENTORY`; from 7d `CARD_RECEIVABLES`, `CASH_DIFFERENCE`; from slice 15b stage 4 `CASH_SHORTAGE_RECEIVABLE`, `CASH_OVERAGE`; from slice 14f `VAT_WITHHELD_RECEIVED`) | BR-SAL-014, BR-SAL-015, BR-COA-007; BR-SAL-018 for a receipt; BR-POS-003, BR-POS-006; BR-POS-009; BR-POS-013; BR-POS-014 | UC-SAL-003, UC-SAL-009 (`CASH`, from slice 14f `VAT_WITHHELD_RECEIVED`); UC-POS-004 (`CASH`), UC-POS-005 (`CASH`, `CASH_DIFFERENCE`, from slice 15b stage 4 `CASH_OVERAGE`); UC-POS-007 (from slice 15b stage 4 `CASH_SHORTAGE_RECEIVABLE`); UC-POS-010 (`CASH_DIFFERENCE`, 10a-2, built 2026-11-27); UC-POS-017 (`CASH`, `CASH_SHORTAGE_RECEIVABLE`, slice 15b stage 5) |
| `SAL_VAT_WITHHOLDING_ABOVE_RATE` | 422 | The IVA a customer withholds from a sale is above the IVA agents' rate in force on the receipt's date times that sale's IVA, rounded half up (slice 14f; the security review of 2026-12-11) | `line` (1-based), `sale` (its number), `vat` (cents), `rateBp` (basis points), `max` (cents) | BR-SAL-035 | UC-SAL-009 (E16) |
| `SAL_VAT_WITHHOLDING_NOT_AGENT` | 422 | A receipt withholds IVA for a customer not marked a withholding agent, or marked but not `ACTIVO` (its mark waiting for approval, or stopped or rejected; slice 14f, the security review of 2026-12-11) | none; `status` (the customer's) when it is marked but not `ACTIVO` | BR-SAL-035, BR-CLI-017 | UC-SAL-009 (E14) |
| `SAL_VAT_WITHHOLDING_TAKEN` | 409 | Another live receipt already withholds the sale's IVA: at most one does while it is live (slice 14f); also a returned cheque's withholding that would come back at its return's void beside a newer one | `line` (1-based), `sale` (its number), `receiptId`, `receipt` (its number) | BR-SAL-035 | UC-SAL-009 (E15), UC-SAL-012 (E12) |
| `SAL_VOID_WINDOW_CLOSED` | 422 | Today is after the sale's DTE cancellation deadline, so it cannot be voided (a credit note is the route) | `until` (ISO date) | BR-SAL-001 | UC-SAL-004 |

### SUP

The codes of UC-SUP-001..009, since slice T-SUP UC-SUP-020..031, and since slice 14b stage 4 UC-SUP-010..015 (the employee record, package `partners.emp`; the codes in the module's one enum, `SupErrorCode`). A CUI or a user another employee has answers `VALIDATION_FAILED` with `NOT_UNIQUE`, an unknown user `REFERENCE_NOT_FOUND`.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `SUP_DOCUMENT_LIMIT` | 422 | The supplier already keeps the most live documents allowed | `max` | BR-SUP-020 | UC-SUP-022 (E4), slice T-SUP |
| `SUP_DOCUMENT_STATUS_INVALID` | 409 | The document is already removed | `status` | BR-SUP-020 | UC-SUP-023 (E3), slice T-SUP |
| `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` | 409 | The employee's bank details are verified already | none | BR-SUP-023 | UC-SUP-014 (E4), slice 14b stage 4 |
| `SUP_EMPLOYEE_BANK_MISSING` | 422 | The employee has no bank details to verify | none | BR-SUP-023 | UC-SUP-014 (E3), slice 14b stage 4 |
| `SUP_EMPLOYEE_BANK_SELF_VERIFY` | 422 | Neither the employee's own user nor whoever last set or changed the employee's bank details verifies them; another person does | `reason` (`self`: the user linked to the employee; `setBy`: who set them), `setBy` (the user id, with `setBy`) | BR-SUP-023, BR-APR-002 | UC-SUP-014 (E5), slice 14b stage 4 |
| `SUP_EMPLOYEE_STATUS_INVALID` | 409 | The action is not allowed in the employee's status: a verification of an inactive employee, or a change to the status it has | `status` | BR-SUP-023 | UC-SUP-014 (E2), UC-SUP-015 (E3), slice 14b stage 4 |
| `SUP_HAS_BALANCE` | 409 | The supplier has a payables balance, so it cannot be made `INACTIVO` or `BLOQUEADO`; asked of `partners.api.SupplierHolds` (implemented by `purchasing`) | `balance` (cents) | BR-SUP-002 | UC-SUP-008 (E5) |
| `SUP_HAS_OPEN_IMPORTS` | 409 | The supplier has import files open or with their close requested, so it cannot be made `INACTIVO` or `BLOQUEADO`; asked of `partners.api.SupplierHolds` (implemented by `purchasing`) | `imports` (count) | BR-SUP-002 | UC-SUP-008 (E7), slice 16c |
| `SUP_HAS_OPEN_ORDERS` | 409 | The supplier has open purchase orders or invoices of its orders neither posted nor discarded (waiting for authorisation, or their differences rejected: user decision 2026-12-08), so it cannot be made `INACTIVO` or `BLOQUEADO`; asked of `partners.api.SupplierHolds` (implemented by `purchasing`) | `orders`, `waitingInvoices` (counts; the second counts the rejected invoices too) | BR-SUP-002 | UC-SUP-008 (E6), slice T-SUP |
| `SUP_NOT_QUALIFIED` | 422 | The supplier lacks what validation needs, at validation or again at final approval | `missing` (list of `FISCAL_VERIFIED`, `LEGAL_DOCS`, `DUE_DILIGENCE`, `CONFLICT_OF_INTEREST`, `BANK_VERIFIED`, `DEBIT_ACCOUNT`) | BR-SUP-006 | UC-SUP-005, UC-SUP-006 (E5) |
| `SUP_STATUS_INVALID` | 409 | The action is not allowed in the supplier's status | `status` | BR-SUP-003 | UC-SUP-005..009; UC-SUP-029 (E5: the third party's supplier is not `ACTIVO`) |
| `SUP_THIRD_PARTY_DPI_DUPLICATE` | 409 | An authorised third party of the company that is not rejected has the DPI | `number` (the other party's) | BR-SUP-021 | UC-SUP-026 (E3), slice T-SUP |
| `SUP_THIRD_PARTY_PROOF_MISSING` | 422 | The authorised third party has no proof attached, so it cannot be approved | none | BR-SUP-021 | UC-SUP-029 (E4), slice T-SUP |
| `SUP_THIRD_PARTY_STATUS_INVALID` | 409 | The action is not allowed in the third party's status, or (its proof) only its requester may take it | `status`, or `requester` `false` | BR-SUP-021 | UC-SUP-027..031, slice T-SUP |

### TRE

The codes of UC-TRE-004..008 and, built with increment 10a (2026-11-26), of UC-TRE-009..025 (bank statements, their reconciliation and card settlements). `TRE_ENTRY_RECONCILED` is raised by treasury's implementation of `ledger.api.EntryVoidHolds`, which the ledger asks in every void of a document (`Postings.voidFor`, `Postings.checkVoid`) and in the manual void, so the voids of other modules answer it too. A card settlement and a movement recorded from a statement line answer the ledger's posting codes as well. The bank movements also answer the ledger's codes of the posting they make (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`), whose `line` is 1 for the bank account the movement is recorded on and 2 for the other side.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` | 409 | The bank account has movements: its ledger account never changes | none | BR-TRE-002 | UC-TRE-004 |
| `TRE_BANK_ACCOUNT_INACTIVE` | 409 | The bank account is inactive and never had a movement: it takes no bank statement (an active one is marked by its first statement) | none | BR-TRE-008 | UC-TRE-009 (E11) |
| `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` | 422 | A card settlement's gross is above the card receivables still unsettled: the balance of the `CARD_RECEIVABLES` account up to the settlement's date, or over all dates | `gross`; `available` (cents, the lower of the two balances) only for a holder of `report.read` (fix round of 10a, 2026-11-27) | BR-TRE-014 | UC-TRE-015 (E5) |
| `TRE_CARD_SETTLEMENT_STATUS_INVALID` | 409 | The card settlement is not `REGISTRADA` (it was voided) | `status` | BR-TRE-014 | UC-TRE-018 (E3) |
| `TRE_CASH_FLOW_ACCOUNT_IS_CASH` | 422 | The account named is the cash (group 111, F-1 b) or lies under it: the cash takes no rubro of cash flow | `accountId`, `code` | BR-TRE-017 | UC-TRE-030 |
| `TRE_COMMITMENT_STATUS_INVALID` | 409 | The commitment is not `PLANIFICADO` (fulfilled or cancelled): it never changes again (slice 14g) | `status` | BR-TRE-021 | UC-TRE-038, UC-TRE-039 |
| `TRE_ENTRY_RECONCILED` | 409 | The entry to void has a line matched in a closed bank reconciliation whose month ends on or after the reversal's date (a void across a closed month, dated today, passes a closed reconciliation of an earlier month: conflict #14, 2026-12-08); the reconciliation is reopened first | `year`, `month`; `bankAccountId` and `statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a, 2026-11-27; a void outside a request, the certification worker's, gets the month only) | BR-TRE-013 | UC-TRE-008, UC-TRE-018, UC-PAY-010, UC-SAL-004, UC-SAL-010, UC-POS-006, UC-JRN-004 (built with 10a); UC-POS-011, UC-SAL-012 (10a-2, built 2026-11-27) |
| `TRE_FUND_AMOUNT_BELOW_OPEN` | 422 | The fund's new amount is below the vouchers it has open (slice 14c-3) | `open` (cents) | BR-TRE-019 | UC-TRE-035 (E7) |
| `TRE_FUND_BALANCE_OPEN` | 409 | The fund still has a ledger balance: it closes at 0 (slice 14c-3) | `balance` (cents) | BR-TRE-019 | UC-TRE-035 (E5) |
| `TRE_FUND_CUSTODIAN_LOCKED` | 409 | The fund's custodian does not change while the fund has an open voucher or a report or a restoring payment waiting for approval: the custodian never approves what replenishes the fund, so who it is does not move around an approval (slice 14c-3 fix) | none | BR-APR-007, BR-PAY-048, BR-TRE-019 | UC-TRE-035 (E9) |
| `TRE_FUND_HAS_OPEN_DOCUMENTS` | 409 | The fund has open vouchers or a report or a restoring payment waiting for approval: it is not closed (slice 14c-3) | none | BR-TRE-019 | UC-TRE-035 (E6) |
| `TRE_FUND_STATUS_INVALID` | 409 | The fund is closed, which is final (slice 14c-3) | `status` | BR-TRE-019 | UC-TRE-035 (E4) |
| `TRE_LINE_AMOUNT_MISMATCH` | 422 | What is recorded from a statement line does not agree with its amount: a movement's kind against the line's sign, or a settlement's net other than the line's amount | `lineAmount`, `amount` (cents), `kind` (the movement's, or `CARD_SETTLEMENT`; since 10a-2 the correction's kind, or `RECEIPT_RETURN`) | BR-TRE-015 | UC-TRE-012 (E3), UC-TRE-015 (E8); UC-POS-010 (E11), UC-SAL-011 (E8), built with 10a-2; UC-PAY-033 (E8, an advance's refund, `kind` `ADVANCE_REFUND`; slice 14c-1 stage c) |
| `TRE_LINE_STATUS_INVALID` | 409 | A statement line named is not usable here: already matched, discarded, of another bank account, of a later statement, or (to discard) matched | `lineId`, `reason` (`MATCHED`, `DISCARDED`, `OTHER_ACCOUNT`, `LATER_STATEMENT`, `OPENING`: the opening line is not discarded, nor settled; `SETTLED`: the line has a registered card settlement, since 10a stage 2; `POSTED`: a live bank movement was recorded from the line, or, for a movement, a live settlement, since the fix round of 10a, BR-TRE-016); with `SETTLED` and `POSTED` also `documentType` (`BANK_MOVEMENT`, `CARD_SETTLEMENT`; `CASH_DEPOSIT_CORRECTION` since 10a-2 stage 1 (built 2026-11-27), `RECEIPT_RETURN` since stage 2 (built 2026-11-27)) and `documentId` | BR-TRE-009, BR-TRE-011, BR-TRE-016 | UC-TRE-011 (E4), UC-TRE-012 (E4, E9), UC-TRE-015 (E8), UC-TRE-025 (E4); UC-POS-010 (E11), UC-SAL-011 (E8), built with 10a-2; UC-PAY-033 (E8; slice 14c-1 stage c) |
| `TRE_MATCH_ITEM_INVALID` | 422 | A book item named is not a live line of the bank account's ledger account dated on or before the statement's month end, or it is already matched | `entryId`, `lineNo`, `reason` (`NOT_BANK_ACCOUNT`, `VOIDED`, `REVERSAL`, `AFTER_MONTH`, `MATCHED`) | BR-TRE-011 | UC-TRE-011 (E5); UC-POS-010 (E11: the deposit's own item, 10a-2) |
| `TRE_MATCH_SHAPE_INVALID` | 422 | A match has no item, several lines and several items (many to many), or no line and fewer than two items (since 10a-2, built 2026-11-27: a match of book items alone needs two or more; before it, no line at all) | `lines`, `items` (their counts) | BR-TRE-011 | UC-TRE-011 (E6) |
| `TRE_MATCH_STATUS_INVALID` | 409 | The match was already removed; or (a card settlement's void) its line was matched while the void waited, so the void is tried again | `status`, `matchId` (the void's) | BR-TRE-011 | UC-TRE-023 (E4), UC-TRE-018 (E11) |
| `TRE_MATCH_UNBALANCED` | 422 | The lines' amounts and the items' amounts of a match do not add up to the same cents (since 10a-2, built 2026-11-27: a match of book items alone whose items do not add up to zero) | `linesTotal` (0 for no line), `itemsTotal` (cents) | BR-TRE-011 | UC-TRE-011 (E7) |
| `TRE_MOVEMENT_STATUS_INVALID` | 409 | The bank movement is not `REGISTRADO` (it was voided) | `status` | BR-TRE-006 | UC-TRE-008 |
| `TRE_OPEN_ITEM_NOT_OPEN` | 422 | The sale or supplier invoice whose expected date is moved has no open balance left (collected, paid or voided), so it is no longer an item of the projection (slice 14g) | `documentType`, `documentId` | BR-TRE-022 | UC-TRE-040 |
| `TRE_RECONCILIATION_DOCUMENT_PENDING` | 409 | A matched entry's document still waits for an outside party (a sale pending certification or cancellation), so the month does not close | `holder` (`SALE`), `entries` (their numbers) | BR-TRE-012 | UC-TRE-013 (E8) |
| `TRE_RECONCILIATION_LINES_INCOMPLETE` | 422 | The statement's opening balance plus its movement lines is not the closing balance given: a line is missing or wrong | `openingBalance`, `linesTotal`, `closingBalance` (cents) | BR-TRE-012 | UC-TRE-013 (E5) |
| `TRE_RECONCILIATION_MATCH_VOIDED` | 409 | A match of the statement names an entry voided since; it is removed first | `entries` (their numbers) | BR-TRE-012, BR-TRE-013 | UC-TRE-013 (E7) |
| `TRE_RECONCILIATION_NOT_LAST` | 409 | A later statement of the bank account is closed or has a live match, so this one is not reopened | `statementId`, `year`, `month` (the later one) | BR-TRE-012 | UC-TRE-024 (E5) |
| `TRE_RECONCILIATION_UNBALANCED` | 422 | The book balance at the month end, less the unmatched book items, plus the unmatched statement lines, is not the closing balance | `bookBalance`, `outstandingBook`, `outstandingBank`, `closingBalance`, `difference` (cents) | BR-TRE-012 | UC-TRE-013 (E6) |
| `TRE_REFERENCE_DUPLICATE` | 409 | Another live document holds the bank reference on the bank account as the same kind of voucher (slice 14b, the bank reference registry) | `documentType` (`SUPPLIER_PAYMENT`, `SAT_PAYMENT`, `BANK_MOVEMENT`, `RECEIPT`, `CASH_DEPOSIT`), `documentId` | BR-TRE-018 | UC-PAY-008 (E14), UC-PAY-025 (E6), UC-TRE-007 (E8), UC-SAL-009 (E13), UC-POS-004 (E11); UC-PAY-033 (E10, a refund's deposit reference; slice 14c-1 stage c) |
| `TRE_REOPEN_BY_CLOSER` | 422 | The person who closed the reconciliation cannot reopen it; another person with `bank.approve` does | none | BR-TRE-012 | UC-TRE-024 (E4) |
| `TRE_RUBRO_INACTIVE` | 422 | The rubro of cash flow named for a commitment is inactive (slice 14g) | `rubroId` | BR-TRE-021 | UC-TRE-037, UC-TRE-038 |
| `TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` | 422 | Slice 14f: a card settlement's commission plus the IVA the processor withheld is not below its gross, so the bank would receive nothing | `gross`, `fee`, `vatWithheld`, `max` (the highest withholding the gross and fee allow) | BR-TRE-014 | UC-TRE-015 (E10) |
| `TRE_STATEMENT_BALANCE_CHAIN` | 422 | A line's running balance is not the balance of the line before it plus its amount (a column or a sign mapped wrong) | `index` (in `lines`, from 0), `expected`, `balance` (cents) | BR-TRE-009 | UC-TRE-009 (E6) |
| `TRE_STATEMENT_BEFORE_FIRST` | 409 | The month is before the bank account's first statement | `year`, `month` (the first statement's) | BR-TRE-009 | UC-TRE-009 (E8) |
| `TRE_STATEMENT_LINE_DUPLICATE` | 409 | Lines of the request were already imported for the bank account, and the request did not ask to skip them | `indexes` (in `lines`, from 0), `count` | BR-TRE-010 | UC-TRE-009 (E5) |
| `TRE_STATEMENT_PREVIOUS_MISSING` | 409 | The bank account has statements but none for the month before the one asked | `year`, `month` (the missing one) | BR-TRE-009 | UC-TRE-009 (E7) |
| `TRE_STATEMENT_PREVIOUS_OPEN` | 409 | The previous month's statement is not closed, so this one takes no match and does not close | `statementId`, `year`, `month` (the previous one) | BR-TRE-011, BR-TRE-012 | UC-TRE-011 (E3), UC-TRE-012 (E4), UC-TRE-013 (E4), UC-TRE-015 (E8); UC-POS-010 (E11), UC-SAL-011 (E8), built with 10a-2 |
| `TRE_STATEMENT_STATUS_INVALID` | 409 | The action is not allowed in the statement's status (an import, a match, a removal, a discard or a close on one that is not `ABIERTO`; a reopen of one that is not `CERRADO`) | `status` | BR-TRE-009, BR-TRE-011, BR-TRE-012 | UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015, UC-TRE-023, UC-TRE-024, UC-TRE-025; UC-POS-010, UC-SAL-011 (10a-2, built 2026-11-27) |
| `TRE_SYSTEM_ACCOUNT_MISSING` | 422 | A system role a card settlement posts by names no account | `role` (`CARD_RECEIVABLES`, `CARD_FEES`, since slice 14f `VAT_WITHHELD_RECEIVED` for a withholding) | BR-COA-007 | UC-TRE-015 (E6) |

## Field error codes

Used in `fieldErrors[].code` on `VALIDATION_FAILED` (and any other error that lists fields). A module may add its own, prefixed like the codes above.

| Code | Meaning | Params |
|---|---|---|
| `REQUIRED` | Missing or null | none |
| `INVALID_FORMAT` | Does not match the expected format (date, NIT, UUID, ...) | `format` |
| `TOO_SHORT` | Shorter than allowed | `min` |
| `TOO_LONG` | Longer than allowed | `max` |
| `OUT_OF_RANGE` | Number or date outside the allowed range | `min`, `max` |
| `NOT_ALLOWED_VALUE` | Value not in the allowed set | `allowed` |
| `NOT_UNIQUE` | Another row in the tenant already has this value | none |
| `REFERENCE_INACTIVE` | The referenced record exists but is inactive | none |
| `REFERENCE_NOT_ALLOWED` | The referenced record exists but is not of a kind allowed here (a grouping account where a posting account is needed) | none |
| `REFERENCE_NOT_FOUND` | A referenced id does not exist in the tenant | none |
| `UNKNOWN_FIELD` | The endpoint does not accept this field: it is unknown or not editable here | none |
