### UC-PAY-069: List the payments to employees

**Goal:** Find a payment to an employee and see who prepared and who decided it.

**Description:** Slice 14c-3 web (BR-PAY-044). Offset paging, default sort `-paymentDate` (then number and id, descending), sortable `paymentDate`, `number` and `bankAmount`; filters `employeeId`, `status` (several), `from` and `to` (the payment date, inclusive) and `q` (part of the PAG number, of the reference or of the employee's code or name). The rows are UC-PAY-061's answer, which since this change also carries `round`, `preparedBy`, `decidedBy` and `decidedAt` (as UC-PAY-042's report does). The suppliers' list (UC-PAY-006) leaves the employees' payments out.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | "Pagos a empleados" |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; not built; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-payments`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each payment's employee, advances, funds, entry and approval round |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-069-01 | The list by status and text, with who prepared and who decided; an invalid sort and a reader without the permission | A payment prepared, then approved | `GET` | `200`, `400`, `403` | `preparedBy`, `decidedBy`, `SORT_FIELD_INVALID` | api |
| TC-PAY-069-02 | On screen: the employee payments' list (slice W2) | The administrator | "Pagos a empleados"; a search that matches nothing | The list with its status chips; the filtered empty state | The chips, the message | e2e |
