### UC-PAY-068: List the advances to employees

**Goal:** Find an employee's advance, and see which wait for payment.

**Description:** Slice 14c-3 web (BR-PAY-044). Offset paging, default sort `-advanceDate` (then number and id, descending), sortable `advanceDate`, `number` and `amount`; filters `employeeId`, `status` (several), `from` and `to` (the advance date, inclusive) and `q` (part of the ANT number, of the purpose or of the employee's code or name). The rows are UC-PAY-048's answer. The suppliers' list (UC-PAY-027) leaves the employees' advances out.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | "Anticipos a empleados" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-advances`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each advance's employee and balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-068-01 | The list by status, employee and text; an invalid sort and a reader without the permission | Three advances, one paid | `GET` | `200`, `400`, `403` | counts, the default order, `SORT_FIELD_INVALID` | api |
| TC-PAY-068-02 | On screen: the employee advances' list (slice W2) | The administrator | "Anticipos a empleados"; a search that matches nothing | The list with its status chips; the filtered empty state | The chips, the message | e2e |

#### Revision of T-TRE stage 2 (2026-12-19)

The list gains the filters `kind` (`EMPLEADO`, `SUELDO`; none means both) and `discountMonth` (`YYYY-MM`, the month of the salary advances' discount date) and each row the fields of UC-PAY-048 (`kind`, `discountDate`, `confirmed`, `payroll`) (BR-PAY-054, TC-PAY-071-01). A bad value answers `400 QUERY_PARAM_INVALID`.
