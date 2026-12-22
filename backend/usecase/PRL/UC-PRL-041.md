### UC-PRL-041: Change the company's payroll settings

**Goal:** Human resources set the company's hour divisor and default frequency.

**Description:** Slice 20a (split from the list's UC-PRL-001: one endpoint per use case). A whole replacement of the settings at the version read; the first change creates the company's row (`If-Match: "0"`). A change applies to the runs computed after it (20d); it never touches a run computed before. **From T-PRL P2 (R-45; built 2026-12-14) the body no longer holds the four provision rates**: the provisions are V270's exact fractions (BR-PRL-029), the rates' columns stay in the table unread, and a body that sends one answers `UNKNOWN_FIELD`; the `defaultFrequency` stays `QUINCENAL` or `MENSUAL` (a file is given `MENSUAL_ANTICIPO` by its own file, UC-PRL-003).

**Revision, T-PRL P4 (N-44; built 2026-12-15).** The body also takes `employerIgssNumber`: the company's employer number at IGSS, digits only, 1 to 20, or `null` to clear it (a text that is not 1 to 20 digits answers `INVALID_FORMAT`, above 20 characters `TOO_LONG`); absent is `null`, as the whole body replaces the settings. It sits in the settings and not on the file, because the company has one (provisional); read with `payroll.read` (UC-PRL-001) and printed by UC-PRL-034 and UC-PRL-033. The audit event `payroll_settings.update` carries the old and new number.

**Revision, V338 wave end (user, 2026-12-21, Q4; BR-PRL-072).** The number is **set once**: this `PUT` sets it only while the settings hold none (as the first authorised Alta does, UC-PRL-022), and a number held is never changed or cleared by it, whatever else the body changes: the body must carry the held number again (the screen's dialog does) or the write is refused (E4). A held number changes only through an authorised `IDENTIDAD` file change (UC-PRL-112, UC-PRL-117), the two-person path. `null` clears it only while it is already empty.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.settings`) |
| Trigger | "Editar política" on "Reglas Guatemala" |

**Preconditions:** Permission `payroll.settings`.

**Postconditions (Success):** The row inserted at `version` 1 or updated one up; an `audit_event` `payroll_settings.update` with the values before and after.

**Rules:** BR-PRL-025, BR-PRL-029 (the rates leave, P2), BR-PRL-072 (the employer's number is set once)

**Implementation Status (T-PRL P2):** The rates leave the body: backend built 2026-12-14 (web built 2026-12-15, stage 3: the dialog and the page show the divisor and the default frequency, which offers `QUINCENAL` and `MENSUAL` only; TC-PRL-041-05). A body with a `*Bp` field answers `UNKNOWN_FIELD` for it, with every other field error; the default frequency takes `QUINCENAL` or `MENSUAL` only (`MENSUAL_ANTICIPO` is a file's). `PayrollSettingsController`; TC-PRL-041-02.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `employerIgssNumber` (`PayrollSettings.kt`, the migration `prl_benefit_accounts`; TC-PRL-041-06 in `PayrollSettingsApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: the first authorised Alta that carries an employer IGSS number writes it to the settings when they hold none (`PayrollSettings.setEmployerIgss`, `MovementAuthorisation`; event `payroll_settings.update`); a number already held is never replaced by an Alta. The V338 rule that the number, once set, cannot be changed by this `PUT` was left unbuilt here and is built at the wave end (below). TC-PRL-041-07 in `PayrollRunApiTest` (as TC-PRL-100-18).

**Implementation Status (V338 wave end, Q4):** Built 2026-12-21 (`track/prl-sec-v338`): `PayrollSettingsService.set` (the `PUT`) refuses to change or clear a held number (E4); the Alta's and the `IDENTIDAD` change's writes (`setEmployerIgss`) are not this path. No database guard: the settings row cannot tell the authorised `IDENTIDAD` write from the `PUT` (both update `employer_igss_number` as the application role), so the rule is the service's, as the Alta's once-only write is. TC-PRL-041-06 rewritten. The screen's hint (`payroll.rules.settings.employerIgssNumberHint`) says it.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/settings` with `If-Match` and the two values |
| 2 | System | Reads the body; locks the company's row (or finds none); compares the version |
| 3 | System | Inserts or updates; writes the audit event |
| 4 | System | `200` with the settings and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.settings` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-025, BR-PRL-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `hourDivisor` not 1 to 744 (`OUT_OF_RANGE`); `defaultFrequency` other than `QUINCENAL`, `MENSUAL` (`NOT_ALLOWED_VALUE`); an unknown field, a provision rate included from P2 (`UNKNOWN_FIELD`). `400`, nothing written |

**E3: Stale version** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match` `428` |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 1): the dialog reads the settings again and takes the version that read gave. Nothing the person edits moved: it says so and "Guardar" saves. Something moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old version |

**E4: The employer's number is held** (at Step 3) `VALIDATION_FAILED` (BR-PRL-072)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The settings hold an employer IGSS number and the body's differs or is absent: `400` with the field error `employerIgssNumber` `NOT_ALLOWED_VALUE`, `params.reason` `HELD`; nothing is written, whatever else the body changes. The format errors of E2 come first. A change goes through an authorised `IDENTIDAD` request (UC-PRL-117), which writes the settings itself |

#### API Endpoint

`PUT /api/v1/payroll/settings`: synchronous. **`If-Match` required** (`"0"` while the company has no row).

```json
{ "hourDivisor": 240, "defaultFrequency": "QUINCENAL", "employerIgssNumber": "1234567" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-041-01 | First change, then a second | A company with no row | PUT at `"0"`, then at `"1"` | `200` twice | `version` 1 then 2; one `audit_event` `payroll_settings.update` each, with before and after | api |
| TC-PRL-041-02 | Every field error | none | `hourDivisor` 0, `defaultFrequency` `SEMANAL`, `aguinaldoBp` 833, `foo` | `400 VALIDATION_FAILED` | The four field errors (`aguinaldoBp` is `UNKNOWN_FIELD` from T-PRL P2); nothing written | api |
| TC-PRL-041-03 | Stale version and no permission | The row at `version` 2 | PUT at `"1"`; PUT by `payroll.read` alone | `412`, `403` | `params.current` 2 | api |
| TC-PRL-041-04 | Changed on screen | Human resources signed in | "Reglas Guatemala", "Editar política", the divisor, "Guardar" | The new divisor shown | | e2e |
| TC-PRL-041-05 | The rates left, on screen (T-PRL P2) | Human resources signed in | "Reglas Guatemala", "Editar política" | The divisor and the default frequency only, which offers `QUINCENAL` and `MENSUAL`; a PUT with `aguinaldoBp` is refused | `UNKNOWN_FIELD` | e2e |
| TC-PRL-041-06 | The employer's IGSS number is set while empty and held afterwards (T-PRL P4; rewritten at the V338 wave end) | A company with no number | PUT with `employerIgssNumber` `1234567`; with `12A4`; with 21 digits; with another number `7654321`; with `null`; with another number and another divisor; with `1234567` and another divisor | `200`, `400`, `400`, `400`, `400`, `400`, `200` | The number stored and audited with before and after; `INVALID_FORMAT`, `TOO_LONG`; the three refusals of a held number are `NOT_ALLOWED_VALUE` with `params.reason` `HELD` and write nothing (version and divisor unchanged, one audit event); the same number with another divisor changes the divisor | api |
| TC-PRL-041-07 | The employer's number set by the first authorised Alta (V338 HR-1) | Settings with no number; settings holding "888" | An Alta carrying "999", approved; the same with "888" held | The number "999"; "888" kept | One `payroll_settings.update` event for the first, none for the second | api |
| TC-PRL-041-08 | Saved by another while editing (GEN-11) | The dialog open with a new divisor; another save through the API | Guardar; a third save; Guardar; Sobrescribir | The notice lists the divisor, stored against typed; nothing written until "Sobrescribir" | The last values are the dialog's | e2e |
| TC-PRL-041-09 | "Usar lo guardado" (GEN-11) | The same | Guardar; "Usar lo guardado"; Guardar | The form takes the stored divisor | The other person's value stays | e2e |

---
