# Error codes

The registry of every error code the API can return (see `CLAUDE.md`, "Errors are codes, not text"). Codes are stable and never reused. The web keeps one translation per code; a code missing there is a bug in the web, not a reason to send text.

| Code | HTTP | Meaning | Params | Rule | Raised by |
|---|---|---|---|---|---|
| `AUTH_UNAUTHENTICATED` | 401 | No valid session | none | | every endpoint |
| `AUTH_FORBIDDEN` | 403 | Authenticated but lacks the permission | `permission` | BR-APR-005 | every endpoint |
| `CSRF_TOKEN_INVALID` | 403 | Missing or wrong XSRF header, or bad `Origin` on a non-GET | none | | every non-GET (ADR-0006) |
| `RESOURCE_NOT_FOUND` | 404 | Id does not exist, or belongs to another tenant | none | ADR-0004 | every by-id endpoint |
| `VALIDATION_FAILED` | 400 | Request failed validation; details in `fieldErrors` | none | | every write |
| `SORT_FIELD_INVALID` | 400 | `sort` names a field outside the endpoint's whitelist | `field`, `allowed` | | every list endpoint |
| `JRN_ENTRY_UNBALANCED` | 422 | Debits and credits differ | `debit`, `credit` (cents) | BR-JRN-001 | UC-JRN (planned) |
| `JRN_PERIOD_CLOSED` | 409 | Period is not open | `period` | BR-JRN-004 | UC-JRN (planned) |
| `JRN_ACCOUNT_NOT_POSTING` | 422 | Line uses a grouping account | `account` | BR-JRN-003 | UC-JRN (planned) |

Planned rows are examples seeded from the Draft rules; they become real when their use case is written.
