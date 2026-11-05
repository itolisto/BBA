# Permissions

The registry of every permission code and of the seeded profiles. Rule: BR-APR-005 (fine-grained RBAC, Confirmed 2026-11-04; BR-APR-004's coarse roles are superseded). Authorization is always decided on the server; `GET /api/v1/me` returns the effective codes only so the UI can hide what the user cannot do. The `Permission` column of every use case cites a code from this file, and a new code is added here in the same change as the use case that needs it.

Status: the code names below are **proposed** (renamed from the prototype's `PROFILES27`, V52 L6768-6776) and need the user's confirmation. The profile contents are the prototype's, unchanged apart from the renames.

## Naming

- `<resource>.<action>`, lowercase. The resource is the English glossary identifier in `snake_case` (`docs/domain/glossary.md`); add the term there first.
- Action vocabulary: `read`, `create`, `update`, `delete`, `submit`, `review`, `approve`, `post`, `void`, `close`, `import`, `export`, plus the specific verbs the prototype uses: `block`, `prepare`, `reconcile`. A new verb needs a reason here.
- One action endpoint maps to one permission (`API_CONVENTIONS.md`, section 4). Segregation of duties (BR-APR-002) is a separate check on top of the permission: holding `journal.approve` never lets the creator approve their own entry.
- `*` is not a permission code. See "Not ported".

## Prototype renames

| Prototype | Here | Why |
|---|---|---|
| `*.view` | `*.read` | One vocabulary with the HTTP verbs |
| `*.edit` | `*.update` | Same |
| `po.*` | `purchase_order.*` | Glossary identifier |
| `invoice.*` | `supplier_invoice.*` | The prototype's `invoice` is the supplier invoice; sales documents are separate |
| `reports.view` | `report.read` | Singular resource |
| `audit.view` | `audit.read` | Read side of the audit log (ADR-0010) |
| `sales.*` | `sale.*` | Singular resource |

## Codes

| Code | Meaning |
|---|---|
| `supplier.read` / `create` / `update` / `review` / `approve` / `block` | Suppliers (UC-SUP) |
| `purchase_order.read` / `create` / `review` / `approve` | Purchase orders (UC-PUR) |
| `supplier_invoice.read` / `review` / `approve` / `post` | Supplier invoices (UC-PUR, UC-PAY) |
| `sat.read` / `import` / `review` / `approve` / `post` | SAT/FEL document import workflow (UC-INT) |
| `journal.read` / `create` / `review` / `approve` / `post` | Journal entries (UC-JRN) |
| `payment.read` / `prepare` / `approve` | Payments (UC-PAY) |
| `bank.read` / `reconcile` / `approve` | Treasury (UC-TRE) |
| `period.close` | Accounting periods (UC-PER) |
| `report.read` | Reports and financial statements (UC-REP, UC-FIN) |
| `audit.read` | Audit log (UC-AUD, ADR-0010) |
| `client.read` / `create` / `update` / `review` / `approve` / `block` | Clients (UC-CLI); from the patch profiles below |
| `sale.read` / `create` / `review` / `approve` | Sales (UC-SAL); from the patch profiles below |

Codes the prototype never had but the contract needs (users, profiles, tenant settings, exports) are added with their use cases in UC-AUTH, UC-ORG and UC-REP.

## Seeded profiles

Defaults created for every new tenant. Editable per tenant is **not** decided (UC-AUTH). Source: `PROFILES27`, eight profiles, no later patch changes them.

| Profile | Permissions |
|---|---|
| `ADMIN` | Every code in this registry, granted explicitly (see "Not ported") |
| `COMPRAS_AUX` | `supplier.read`, `supplier.create`, `supplier.update`, `purchase_order.read`, `purchase_order.create`, `supplier_invoice.read`, `sat.read`, `sat.import` |
| `COMPRAS_REV` | `supplier.read`, `supplier.review`, `purchase_order.read`, `purchase_order.review`, `supplier_invoice.read`, `supplier_invoice.review`, `sat.read`, `sat.import`, `sat.review` |
| `LOG_GER` | `supplier.read`, `supplier.approve`, `supplier.block`, `purchase_order.read`, `purchase_order.approve`, `supplier_invoice.read`, `supplier_invoice.approve` |
| `CONTADOR` | `journal.read`, `journal.create`, `journal.post`, `supplier.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sat.read`, `sat.import`, `sat.review`, `sat.post`, `report.read` |
| `TESORERIA` | `payment.read`, `payment.prepare`, `bank.read`, `bank.reconcile`, `supplier.read`, `report.read` |
| `FIN_GER` | `payment.read`, `payment.approve`, `journal.read`, `journal.review`, `journal.approve`, `bank.read`, `bank.approve`, `period.close`, `report.read`, `sat.read`, `sat.approve` |
| `AUDITOR` | `supplier.read`, `journal.read`, `payment.read`, `bank.read`, `report.read`, `audit.read`, `sat.read` |

Added by a later prototype patch (V52 L6957-6960) and not in BR-APR-005's list of eight, so **to confirm** before they are seeded:

| Profile | Permissions |
|---|---|
| `VENTAS_AUX` | `client.read`, `client.create`, `client.update`, `sale.create`, `sale.read` |
| `VENTAS_REV` | `client.read`, `client.review`, `sale.read`, `sale.review` |
| `COM_GER` | `client.read`, `client.approve`, `client.block`, `sale.read`, `sale.approve` |

## Not ported

Defects of the prototype that must not become behavior here:

- **Wildcard `*` for `ADMIN`.** A wildcard silently grants every future permission. `ADMIN` lists its codes explicitly, so a new permission is a visible change.
- **Unknown or missing profile falls back to `ADMIN`.** Here it is the opposite: no profile means no permissions (`AUTH_FORBIDDEN`).
- **Checks that pass when the check function is missing** (fail-open). Every endpoint checks on the server and denies by default.
- **Profile assignment kept in browser storage.** A user's profile is server data only, changed by a permission-checked, audited endpoint (ADR-0010). A permission change raises the user's permission version, so the per-request probe applies it within seconds (ADR-0006).
- **Passwords of the demo users.** Never copied; seeds use generated passwords (ADR-0011).
