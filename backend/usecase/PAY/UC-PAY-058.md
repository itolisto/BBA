### UC-PAY-058: See a supplier's regularisation note

**Goal:** Read one note with its round, entry and what holds it.

**Description:** Slice 14d-2 (BR-PAY-051). The note's figures, `held` by pending and posted payments and `open` (its amount less what they hold, 0 until posted), its supplier-side account, entry and reversal.

| Field | Value |
|---|---|
| Primary Actor | Accountant or treasurer |
| Trigger | The note's page |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-051

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-regularisations/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reads the note and its holds; answers |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-058-01 | The page of a note, its open amount and another company's id | A posted note | Get it; get an unknown id | `200` with `open`, `404` | open, held | api |
