package com.bbacore.payroll.prl

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "PRL" (slices 20a to 20c; the later stages' codes are under "PRL (planned)" until they are built). */
internal enum class PrlErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-PRL-022 (slice 20c): rows of an attendance file, or a correction, cannot be taken; `params.rows` (`{row, issue}`). */
    PRL_ATTENDANCE_ROW_INVALID(422),

    /** BR-PRL-035 (slice 20g): a live payment of the kind and month exists; `params.payment` (its number). */
    PRL_CONTRIBUTION_EXISTS(409),

    /** BR-PRL-035 (slice 20g): the month's approved runs owe nothing of the kind. */
    PRL_CONTRIBUTION_NOTHING_DUE(422),

    /** BR-PRL-035 (slice 20g): the action is not allowed in the contribution payment's status; `params.status`. */
    PRL_CONTRIBUTION_STATUS_INVALID(409),

    /**
     * BR-PRL-046, BR-PRL-050 (T-PRL P3, P4): a loan's balance or a benefit application the close finds differs from the run's lines;
     * `params.employees` (their codes).
     */
    PRL_DEDUCTION_CHANGED(409),

    /** BR-PRL-019: the employee has a labour file, or another file has the code; `params.field`. */
    PRL_EMPLOYEE_FILE_EXISTS(409),

    /** BR-PRL-019: the employee partner is not `ACTIVO`, or the file is `BAJA`; `params.status`. */
    PRL_EMPLOYEE_NOT_ACTIVE(409),

    /** BR-PRL-023 (slice 20c): the period's novedades are in use, by a run or a pre-invoice; `params.reason` (`RUN`, `BILL`). */
    PRL_NOVELTIES_IN_USE(409),

    /** BR-PRL-023 (slice 20c): the action is not allowed in the period's novelty status; `params.status`. */
    PRL_PERIOD_STATUS_INVALID(409),

    /** BR-PRL-038: no legal parameter of the key in force on the date; `params.key`, `params.date`. */
    PRL_LEGAL_PARAMETER_MISSING(422),

    /** BR-PRL-022 (slice 20b): the contract line is not a `PUESTO` in force on the date, of an `INSTITUCIONAL` customer's contract. */
    PRL_POST_NOT_IN_FORCE(422),

    /** BR-PRL-020, BR-PRL-017: below the minimum wage in force on the salary's date; `params.minimum`, `params.key`. */
    PRL_SALARY_BELOW_MINIMUM(422),

    /** BR-PRL-023 (slice 20c): the validator imported, corrected or recorded something of the period. */
    PRL_VALIDATOR_IS_CONTRIBUTOR(403),

    /** BR-PRL-030 (slice 20d): the approver or rejecter validated the period's novedades; the preparer is the engine's bar. */
    PRL_APPROVER_IS_VALIDATOR(403),

    /** BR-PRL-030 (slice 20d): the period's novedades are not validated (now, or any more: a draft computed on a validation since reopened). */
    PRL_NOVELTIES_NOT_VALIDATED(409),

    /** BR-PRL-030 (slice 20d): whoever validated the period's novedades prepares neither a run of it nor its recomputation. */
    PRL_PREPARER_IS_VALIDATOR(403),

    /** BR-PRL-030 (slice 20d): a live ordinary run of the period and frequency exists; `params.run`. */
    PRL_RUN_EXISTS(409),

    /** BR-PRL-054 (T-PRL-RUN RUN-2): only the advance's preparer recalls it. */
    PRL_RECALL_NOT_PREPARER(422),

    /** BR-PRL-030 (slice 20d): no active labour file of the frequency is paid in the period. */
    PRL_RUN_EMPTY(422),

    /** BR-PRL-035 (slice 20g): a live payment of a month's IGSS or IRTRA covers the run; its approval and void wait for that payment's void. */
    PRL_RUN_CONTRIBUTIONS_PAID(409),

    /**
     * RETIRED (V338 HR-2 stage 2a, 2026-12-20; never raised, never reused): HR-1's stopgap for a movement recorded, corrected or withdrawn after
     * the run was computed, replaced by the "Control de personal" gate ([PRL_PERSONNEL_NOT_CONFIRMED], BR-PRL-076).
     */
    PRL_RUN_MOVEMENTS_CHANGED(409),

    /**
     * BR-PRL-057 (RUN-3, UC-PRL-021 E9, UC-PRL-022 E13): a monthly entry of the run's period and frequency was saved or discarded after the run was
     * last computed; the run is recomputed first; `params.employees` (the codes).
     */
    PRL_RUN_ENTRIES_CHANGED(409),

    /** BR-PRL-057 (RUN-3, UC-PRL-095 E5, UC-PRL-087 E2, E3): the period's run left its draft, or the entry is not a draft; `params.status`. */
    PRL_MONTHLY_ENTRY_FROZEN(409),

    /** BR-PRL-057 (RUN-3, UC-PRL-095 E3, UC-PRL-086 E2): the period closes no month, or the file's frequency is not the one it closes. */
    PRL_MONTHLY_ENTRY_PERIOD_INVALID(422),

    /**
     * BR-PRL-057, BR-PRL-070 (RUN-3): a concept the file does not allow, the hours of a fixed-salary file as a novelty, an entry for a guard, hours or
     * productivity without the file's permission; `params.concept`, `params.employees` (the codes).
     */
    PRL_CONCEPT_NOT_ALLOWED(422),

    /** BR-PRL-032 (slice 20d): the run is paid; its payment is voided first. */
    PRL_RUN_PAID(409),

    /** BR-PRL-030 (slice 20d): the action is not allowed in the run's status; `params.status`. */
    PRL_RUN_STATUS_INVALID(409),

    /** BR-PRL-031 (slice 20d): a system role the entry posts to names no account; `params.role`. */
    PRL_SYSTEM_ACCOUNT_MISSING(422),

    /** BR-PRL-033 (slice 20e): employees of the run have no verified bank details (the partner's flag); `params.employees` (their codes). */
    PRL_BANK_NOT_VERIFIED(422),

    /** BR-PRL-036 (slice 20h): the period of an `AGUINALDO` run ends on 30 November, of a `BONO14` run on 30 June; `params.expected` (`MM-DD`). */
    PRL_BENEFIT_PERIOD_INVALID(422),

    /** BR-PRL-036 (slice 20h): a chosen employee cannot be paid the half; `params.employee`, `params.code`, `params.reason` (`ALREADY_PAID`, `NO_FIRST_HALF`, `NOTHING_DUE`). */
    PRL_BENEFIT_EMPLOYEE_INVALID(409),

    /** BR-PRL-036 (slice 20h): a first half is not voided while a live second half follows it; `params.run` (the second half's id). */
    PRL_BENEFIT_HALF_IN_USE(409),

    /**
     * BR-PRL-040 (T-PRL P1): the payer of a run prepared, reviewed, approved or closed it; `params.role` (`PREPARER`, `REVIEWER`,
     * `APPROVER`, `CLOSER`). BR-PRL-050 (T-PRL P4): the payer of a benefit application requested or approved it; `params.role`
     * (`PROPOSER`, `APPROVER`).
     */
    PRL_PAYER_NOT_INDEPENDENT(422),

    /** BR-PRL-021 (T-PRL P2): the payment of an `ANTICIPO` run is not voided while a live settlement of its month nets the advance; `params.run` (the settlement's id). */
    PRL_ADVANCE_SETTLED(409),

    /** BR-PRL-055 (T-PRL-RUN RUN-2): the cut's asset account or bank is missing, inactive, not GTQ, not a posting asset account, or the two are the same. */
    PRL_ADVANCE_ACCOUNT_INVALID(422),

    /** BR-PRL-054 (RUN-2): an amount above what the employee has earned to the 15th, not confirmed; `params.employees`. */
    PRL_ADVANCE_EXCESS_UNCONFIRMED(422),

    /** BR-PRL-054 (RUN-2): the load was not confirmed by the submitter, or what it rests on changed since; nothing is submitted or approved. */
    PRL_ADVANCE_LOAD_UNCONFIRMED(409),

    /** BR-PRL-054 (RUN-2): the month's periodicity and earned salary are not confirmed. */
    PRL_ADVANCE_MONTH_UNCONFIRMED(422),

    /** BR-PRL-054 (RUN-2): an amount above what the employee earns to the end of the month; `params.employees`. */
    PRL_ADVANCE_OVER_CEILING(422),

    /** BR-PRL-054 (RUN-2): a cut's rule is out of range, names an employee that is not in the cut, or an omission has no reason. */
    PRL_ADVANCE_RULE_INVALID(422),

    /** BR-PRL-054 (RUN-2): a cut that pays nothing is not confirmed. */
    PRL_ADVANCE_ZERO_UNCONFIRMED(422),

    /** BR-PRL-056 (RUN-2): the advances' asset account does not agree with its entries before a settlement posts; `params.account`. */
    PRL_ADVANCE_UNRECONCILED(409),

    /** BR-PRL-021 (T-PRL P2): a `MENSUAL_ANTICIPO` settlement is prepared while the month's live advance is not `PAGADA`; `params.run` (the advance's id), `params.status`. */
    PRL_ADVANCE_UNPAID(409),

    /** BR-PRL-041 (T-PRL P2, N-45): labour files of the run have no cost centre or no business line; `params.employees` (their codes). */
    PRL_EMPLOYEE_DIMENSION_MISSING(422),

    /** BR-PRL-026 (T-PRL P2): the earnings less the IGSS, the ISR and the advance netted leave employees below 0; `params.employees` (their codes). */
    PRL_NET_NEGATIVE(422),

    /** BR-PRL-033 (T-PRL P1): the cheques of a payment are not those the run's employees paid by cheque need; `params.employees` (their codes). */
    PRL_CHEQUES_MISMATCH(422),

    /** BR-PRL-031 (slice 20d): the run's entry would hold more lines than an entry may (500); `params.lines`, `params.maximum`. */
    PRL_ENTRY_TOO_LARGE(422),

    /** BR-PRL-042 (T-PRL P3): the employee already has a pay change waiting for its decision; `params.change` (its id). */
    PRL_CHANGE_PENDING(409),

    /** BR-PRL-042 (T-PRL P3): the pay change is not `PENDIENTE`; `params.status`. */
    PRL_CHANGE_STATUS_INVALID(409),

    /** BR-PRL-042 (T-PRL P3): the effective date is not the 1st or the 16th, is before the hire or is already taken; `params.reason`. */
    PRL_CHANGE_DATE_INVALID(422),

    /** BR-PRL-042 (T-PRL P3): the salary typed back to approve a `SUELDO` change is not the proposed one. */
    PRL_CHANGE_CONFIRMATION_MISMATCH(422),

    /** BR-PRL-047 (T-PRL P3): the staff document is not `PENDIENTE`; `params.status`. */
    PRL_DOCUMENT_STATUS_INVALID(409),

    /** BR-PRL-042, BR-PRL-047 (T-PRL P3): a run is not submitted while a change or a document of its employees is pending; `params.employees`. */
    PRL_CHANGES_PENDING(409),

    /** BR-PRL-046 (T-PRL P3): the instalment of a loan is outside the principal's 24th to 5th; `params.minimum`, `params.maximum` (cents). */
    PRL_LOAN_INSTALMENT_INVALID(422),

    /** BR-PRL-060 (RUN-4): the month's override of a loan's instalment is above the loan's balance; `params.balance` (cents), or `params.employees` at a recomputation. */
    PRL_LOAN_OVERRIDE_INVALID(422),

    /** BR-PRL-061 (RUN-4): a file whose ISR method is `OPERADOR` has no entry for the month; `params.employees` (their codes). */
    PRL_ISR_ENTRY_MISSING(422),

    /** BR-PRL-059 (RUN-4): T-TRE refuses a decision on a salary advance; `params.advances` (their ids), `params.reason` (`NOT_OPEN`, `NOT_CONFIRMED`, `NOT_DUE` or `CLAIMED`). */
    PRL_SALARY_ADVANCE_REFUSED(422),

    /** BR-PRL-059 (RUN-4): an employee has a salary advance due in the settlement and no decision on it; `params.employees` (their codes). */
    PRL_SALARY_ADVANCE_UNDECIDED(422),

    /** BR-PRL-048 (T-PRL P4): a live (`PENDIENTE` or `APROBADO`) opening exists for the benefit and cycle; `params.opening` (its id). */
    PRL_OPENING_EXISTS(409),

    /** BR-PRL-048, BR-PRL-050 (T-PRL P4): the opening or the application is not in the status the action needs; `params.status`. */
    PRL_BENEFIT_STATUS_INVALID(409),

    /**
     * BR-PRL-050 (T-PRL P4): the amount exceeds the cycle's balance less its other `AUTORIZADA` applications;
     * `params.available`, `params.requested` (cents).
     */
    PRL_BENEFIT_BALANCE_EXCEEDED(422),

    /** BR-PRL-050, BR-PRL-036 (T-PRL P4): a 20h run nets the paid application, so it is not voided; `params.run` (the run's id). */
    PRL_APPLICATION_NETTED(409),

    /** BR-PRL-052 (T-PRL-RUN RUN-1): a run is not returned or voided while a held case of it is live, or a lot of it is paid; `params.cases`. */
    PRL_CASES_OPEN(409),

    /** BR-PRL-052: at the release the lines of the case's outcome differ from those stored at the answer; `params.employee` (the code). */
    PRL_CASE_CHANGED(409),

    /** BR-PRL-052: the outcome does not apply to the case; `params.outcome`, `params.reason`. */
    PRL_CASE_OUTCOME_INVALID(422),

    /** BR-PRL-052: the action is not allowed in the held case's stage; `params.stage`. */
    PRL_CASE_STATUS_INVALID(409),

    /** BR-PRL-035: a month's contribution payment waits for the unpaid lots and open cases of its runs; `params.runs`. */
    PRL_CONTRIBUTION_RUNS_PENDING(409),

    /** BR-PRL-033, BR-PRL-051: a lot is paid from the run's bank, which the first lot's payment fixed; `params.bankAccountId`. */
    PRL_LOT_BANK_MISMATCH(422),

    /** BR-PRL-033: the payment of a lot is not voided while a later lot of the run exists; `params.lot` (its number). */
    PRL_LOT_LATER_EXISTS(409),

    /** BR-PRL-051: the lot is not in the status the action needs; `params.status`. */
    PRL_LOT_STATUS_INVALID(409),

    /** Retired 2026-12-19 with the month-end close (V338:Q5, T-PRL-RUN RUN-1): kept so the code is never reused; nothing raises it. */
    @Deprecated("Retired: a run has no closer; the makers' bar is PRL_MAKER_NOT_INDEPENDENT (BR-PRL-053)")
    PRL_CLOSER_NOT_INDEPENDENT(422),

    /** BR-PRL-053: the one returning an approved run, answering or releasing a case is a maker of the run; `params.role`, `params.source`. */
    PRL_MAKER_NOT_INDEPENDENT(422),

    /** BR-PRL-051: the payment method or bank details of employees changed since the submission's snapshot; `params.employees` (their codes). */
    PRL_RECIPIENT_CHANGED(409),

    /**
     * BR-PRL-077, BR-PRL-078 (V338 HR-3): the employee has an open file change in the scope, or a pending change of the employer's IGSS
     * number exists; `params.change` (its id).
     */
    PRL_FILE_CHANGE_OPEN(409),

    /** BR-PRL-078 (V338 HR-3): the file change is not in the status the action needs; `params.status`. */
    PRL_FILE_CHANGE_STATUS_INVALID(409),

    /** BR-PRL-077 (V338 HR-3): every field of the change equals its value in force. */
    PRL_FILE_CHANGE_NO_CHANGE(422),

    /** BR-PRL-077 (V338 HR-3): a run of the file's frequency is past `BORRADOR`, so the change waits; `params.run` (the run's id). */
    PRL_FILE_CHANGE_RUN_LOCKED(409),

    /** BR-PRL-077 (V338 HR-3): the values the request saw are no longer in force; `params.fields` (their names). */
    PRL_REQUEST_STALE(409),

    /** BR-PRL-079 (V338 HR-3): the note that returns or closes a request says nothing. */
    PRL_DECISION_NOTE_INVALID(422),

    /**
     * BR-PRL-082 (V338 HR-5): a finiquito draft cannot be computed; `params.reason` (`APPLIED_EXCEEDS_EARNED`, `VACATION_NEGATIVE`,
     * `MONTHS_INVALID`, `BASE_MISSING`), and `params.concept` (`AGUINALDO`, `BONO14`) with `APPLIED_EXCEEDS_EARNED`.
     */
    PRL_SETTLEMENT_INVALID(422),

    /** BR-PRL-071 (V338 HR-1): no open fortnight takes the movement; `params.reason` (`NO_PERIOD`, `RUN_PAST_DRAFT`). */
    PRL_MOVEMENT_PERIOD_CLOSED(409),

    /** BR-PRL-071, BR-PRL-074 (V338 HR-1): the movement's date is outside the open fortnight, or before the hire; `params.min`, `params.max`. */
    PRL_MOVEMENT_DATE_INVALID(422),

    /** BR-PRL-071 (V338 HR-1): the employee already has a live movement (a draft or a registered one); `params.movement` (its id). */
    PRL_MOVEMENT_PENDING(409),

    /** BR-PRL-071 (V338 HR-1): the movement is not in the status the action needs; `params.status`. */
    PRL_MOVEMENT_STATUS_INVALID(409),

    /** BR-PRL-072 (V338 HR-1): another file (terminated ones and pending hires included) has the CUI or the IGSS affiliation; `params.field` (`cui`, `igssNumber`). */
    PRL_HIRE_IDENTITY_TAKEN(409),

    /** BR-PRL-072 (V338 HR-1): the employer IGSS number the Alta carries is not the company's, or not the one the pending Altas propose; `params.expected`. */
    PRL_EMPLOYER_IGSS_MISMATCH(422),

    /** BR-PRL-076 (V338 HR-2): the answer does not match the fortnight's movements of the kind; `params.reason` (`NONE_TO_DECLARE`, `MOVEMENTS_EXIST`, `DRAFTS_EXIST`), `params.kind`. */
    PRL_DECLARATION_INVALID(409),

    /** BR-PRL-076 (V338 HR-2): the fingerprint the client saw is not the current one; `params.kind` for a declaration. */
    PRL_CONTROL_CHANGED(409),

    /** BR-PRL-076 (V338 HR-2): the control is not confirmed or its roster changed; `params.reason`, `params.kinds`. */
    PRL_PERSONNEL_NOT_CONFIRMED(409),

    /** BR-PRL-081 (V338 HR-4): the run's personnel annex is not the one frozen at its submission, or it has none; `params.reason` (`CHANGED`, `NO_ANNEX`), `params.employees`. */
    PRL_ANNEX_CHANGED(409),

    /**
     * BR-PRL-062 (T-PRL-RUN RUN-5): an employee the run pays has no card saved on the current figures; `params.employees` (the codes, at most 100).
     * Raised by the report's generation (UC-PRL-092 E8); the submission's own gate (UC-PRL-021) is built after RUN-4.
     */
    PRL_CARDS_UNSAVED(409),

    /**
     * BR-PRL-062 (RUN-5, UC-PRL-021 rev.): the report the submission names is not the run's latest, is already checked or no longer matches the
     * figures; `params.reason` (`SUPERSEDED`, `CHANGED`, `ALREADY_CHECKED`). Declared with the registry; the submission's gate is built after RUN-4.
     */
    PRL_OPERATOR_REPORT_STALE(409),

    /**
     * BR-PRL-062 (RUN-5, UC-PRL-021 rev.): the submission names no report, does not confirm the check, or names another user's report;
     * `params.reason` (`NO_REPORT`, `NOT_CONFIRMED`, `OTHER_AUTHOR`). Declared with the registry; the submission's gate is built after RUN-4.
     */
    PRL_OPERATOR_REPORT_NOT_CHECKED(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "PRL". [PrlPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class PrlPermission(
    override val code: String,
) : PermissionCode {
    APPROVE(PrlPermissions.APPROVE),
    ATTENDANCE(PrlPermissions.ATTENDANCE),
    CHANGE_APPROVE(PrlPermissions.CHANGE_APPROVE),
    EMPLOYEE(PrlPermissions.EMPLOYEE),
    PAY(PrlPermissions.PAY),
    PAYMENT_CONTROL(PrlPermissions.PAYMENT_CONTROL),
    PREPARE(PrlPermissions.PREPARE),
    READ(PrlPermissions.READ),
    REVIEW(PrlPermissions.REVIEW),
    SETTINGS(PrlPermissions.SETTINGS),
    VALIDATE(PrlPermissions.VALIDATE),
    VOID(PrlPermissions.VOID),
}

internal object PrlPermissions {
    const val APPROVE = "payroll.approve"
    const val ATTENDANCE = "payroll.attendance"
    const val CHANGE_APPROVE = "payroll_change.approve"
    const val EMPLOYEE = "payroll.employee"
    const val PAY = "payroll.pay"
    const val PAYMENT_CONTROL = "payroll.payment_control"
    const val PREPARE = "payroll.prepare"
    const val READ = "payroll.read"
    const val REVIEW = "payroll.review"
    const val SETTINGS = "payroll.settings"
    const val VALIDATE = "payroll.validate"
    const val VOID = "payroll.void"
}

@Component
internal class PrlPermissionCatalog : PermissionCatalog {
    override val permissions = PrlPermission.entries
}
