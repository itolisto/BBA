# T-TILL use-case lists (approved by the user, 2026-12-24)

T-TILL (`track/till-v344`) improves the store counter ("Punto de venta") for 0.344.0: a warning before losing an open ticket, the receiver and subtotal at payment, the consumer-final (CF) limit said before sending, the way to the credit notes, clearer credit terms, and the new rule that a CF sale takes no credit note.

- **Driven by:** V344:Q4 (N-111, N-112, N-113), V344:R-74, V344:R-90, and gap 3 of section 5 of `docs/reviews/2026-12-24-prototype-v344.md`.
- **Web and docs only.** The store supervisor's void uses T-REF's permission; here no endpoint, permission, error code, migration, seed, use case id or rule id is added. The server already sends what the screens need (`receiver.idKind`, `voidableUntil`).
- **Decided out:** a NIT typed at payment (R-87), a change to cash refunds (R-91), the practice till (N-4 b), V344's hard-coded search alias, its cashier menu.

Paths: `sales/` is `web/projects/areas/sales/src/`, `shell/` is `web/projects/web/src/app/shell/`, `core/` and `ui/` are `web/projects/{core,ui}/src/lib/`.

## 1. Entities

None.

## 2. Use cases (all revised, none new)

| UC | What changes | Endpoint, permission |
|---|---|---|
| UC-SAL-003 | A11: leaving with an open ticket; receiver and subtotal at payment; the CF hint; the link to the notes. E9 step 2: the counter warns before sending. A4 step 2: the credit text | Unchanged; `sale.create` with `cash.operate` |
| UC-SAL-002 | The sale page says a CF sale takes no note and how it is corrected | Unchanged; `sale.read` |
| UC-SAL-004 | "Anular venta" for the store supervisor, on a cash CF sale of an open cash session (V344:R-74a) | T-REF's; `sale.void_till` |
| UC-SAL-036 | Trigger: also from the counter. The form offers cash sales too, and stops on a CF sale | Unchanged; `sale_note.create` |
| UC-AUTH-003 | Step 1: the sign-out question names the open ticket; refused while a sale is posting | Unchanged |
| UC-AUTH-020 | Steps 1 and 10: the same for "Cambiar empresa"; the reload after a switch never asks | Unchanged |
| UC-AUTH-004 | The menu search finds the notes by "ajustes de facturas" | Unchanged |

There is no UC-SHELL: the menu and its search belong to UC-AUTH-004 (`web/e2e/menu.rail.spec.ts:164`). `backend/usecase/UseCase-POS.md:33` and `:46` still say the counter has no credit; they are corrected in the same change.

## 3. Rules

None new or changed here. Enforced or explained: BR-TAX-004, BR-SAL-001, BR-SAL-002 (T-REF revises it for R-74), BR-APR-007, BR-SAL-046 to 048, BR-CLI-001, BR-CLI-007.

## 4. Design

### 4.1 Leaving with an open ticket (N-111)

V344 asks on its menu and on sign-out, and refuses while posting (ASTRA344 L20289-20297, L20316, L20322). Closing the tab asks nothing there (its `beforeunload` only saves data, L10757); ours does.

**Two pieces, reusable by any page:**

| Piece | Where | Does |
|---|---|---|
| `PageLeave` | new `core/navigation/page-leave.ts` | Holds the state of the page on show: `free`, `open` (with the question's texts) or `busy` (with a message). Listens to `beforeunload` only while not free. `release()` lets a reload ordered by the app pass |
| `leaveGuard` | new `ui/leave-guard.ts`, a `CanDeactivateFn` | Asks through `ConfirmDialogService`; says the busy message with `ToastService` |

They are split because `core` may not import `ui`, and the shell needs the state without loading the dialog (`web/scripts/check-boundaries.sh:51`, `check-initial.mjs`).

**The counter's state:** no lines is `free`; lines while `issueLock` runs (`sales/counter/counter-page.ts:211`) is `busy`; lines otherwise is `open`.

**The guard's order matters:**
1. Signed out: let it pass. `SessionService.lost()` and `signOut()` mark the session as ended and then navigate (`core/session/session.service.ts`). An expired session can arrive while a sale is posting, so this check goes before the next one.
2. `busy`: refuse, "La factura se está emitiendo. Espere a que termine para salir."
3. `open`: ask "¿Descartar el ticket y salir?", with "Seguir con el ticket" and "Descartar y salir".

| Way out | Behaviour |
|---|---|
| Menu, links, browser Back | The guard on `punto-de-venta` (`sales/sales.routes.ts`) |
| "Cerrar sesión" | Asked **before** the server call (`shell/shell-layout.ts`, `signOut`). One dialog: the ticket is the existing question's `warning` line |
| "Cambiar empresa" | The same, as a warning line in `change-company-dialog.ts`. After the switch, `release()` before `location.assign` (`shell-layout.ts:130`) |
| Another tab switched company | `release()`, then the reload (`session.service.ts:34`). It never asks: staying would sell in the new company from the old one's screen |
| Close or reload the tab | The browser's own prompt. Its text cannot be ours, and while posting it can only warn, not prevent |
| Session expired | No question. The ticket is lost, as today; sign-in returns to the counter |
| Changing "Sucursal" | No question: the router ignores query changes for this guard |

**Browser Back, cancelled.** By default Angular rewrites the history entry, so the next Back skips a page and the entry loses its "Volver" origin. `app.config.ts:19` gets `withRouterConfig({ canceledNavigationResolution: 'computed' })`. It applies to the whole app and was only read in Angular's source, so stage 1 builds it first and runs `--e2e-all` once; if another screen moves, it is dropped and the skipped Back is recorded as a known limit.

**Who could adopt it later (not in this track):** the forms that keep a long draft: the sale, quote, receipt and note forms, purchasing's order, payment and import forms, the journal entry, inventory's adjustment, transfer and opening forms, and the budget and store-credit matrix grids.

### 4.2 The payment panel (N-112, E9, R-74)

In `sales/counter/counter-page.html:189-209`, from top to bottom:
- **Receiver:** the legal name with "NIT" or "CUI" and its number, or "Consumidor Final · CF". It is what the server freezes on the sale (`SaleService.kt:338-341`).
- **Subtotal**, before the discount, only when there is one (`summary().totals.subtotal`); then the saving, the total and the count, as today.

**When the customer is CF, one notice, never both:**

| Total | Notice | "Emitir factura" |
|---|---|---|
| Below Q2,500.00 | A hint, once "Cobrar" is pressed: this invoice will take no credit note; it can only be voided, within its month and by another person; to allow returns, identify the customer | Enabled. No extra question per sale |
| Q2,500.00 or more | A warning, from the ticket on: identify the customer | Disabled, with its reason |

Both notices carry **"Identificar al cliente"**, which reads the active customers again (today they are read once, at the start) and puts the focus in the customer box. The limit is the web's `FINAL_CONSUMER_LIMIT` (`sales/sale-rules.ts:40`), as on "Nueva factura"; the server still decides.

**Requesting a new customer** shows only for `customer.create`, which the cashier (`CAJERO`) does not hold and `VENTAS_AUX` does. It opens `/socios/clientes?nuevo=si` in a new tab, so the ticket stays. The text says a new customer needs approval by others first (BR-CLI-001), so it does not solve the sale in hand. Without the permission, the warning says someone from sales must request it.

### 4.3 From the counter to the notes, and the credit text (N-113)

**The link.** "Devoluciones y notas" in the counter's header, for `sale_note.create` (the cashier holds it), opens `/ventas/notas-de-credito-y-debito/nueva` with "Volver a Punto de venta". The supervisor's co-signature stays as built (BR-SAL-042).

**A problem found:** opened without a sale, that form lists only credit sales with a balance (`loadCreditSales`, `sales/notes/sale-note-form-page.ts`), so a cash sale from the till could not be chosen. The form will also list the chosen customer's certified cash sales of the last 60 days, and will leave out Consumidor Final. The invoice finder of N-107 can replace this picker later.

**The credit text.** V344 says "Descuento por nómina" (L19649). Ours, from BR-SAL-046 to 048:

> Crédito del asociado, por descuento por planilla: los abarrotes se descuentan completos el mes siguiente; los souvenirs, en cuotas mensuales desde el mes siguiente, según la matriz vigente. Si la venta lleva otros productos, queda fuera del descuento y se cobra con recibo. No suma al efectivo ni a las tarjetas de su caja.

It gives no number of instalments: the cashier may not read the matrix (`store_credit.read`).

### 4.4 A CF sale takes no credit note (R-74)

T-TILL owns these screens and texts; T-REF stage 1 owns the server's refusal.

- **Offers:** `creditNoteOffered` and `cashNoteOffered` (`sales/sale-note-rules.ts:189`, `:343`) refuse `receiver.idKind` `CF`, as `debitNoteOffered` does (`:468`).
- **Sale page:** for a certified CF sale, to holders of `sale_note.create`, `sale.void` or `sale.void_till`: "Consumidor Final: no admite notas de crédito ni de débito. Solo se corrige anulándola, hasta el {fecha}, y la anula una persona distinta de quien la emitió." The date is the server's `voidableUntil`.
- **The supervisor's void (V344:R-74a).** `sale-page.ts:713` offers "Anular venta" also to `sale.void_till`, when the sale is to CF, paid in cash and its cash session is open; the server decides. The till's hint says the store supervisor voids it while the cash session is open, and finance after that.
- **After that date:** it says only that the term ended. Today's text says "corresponde una nota de crédito" (`sales.page.windowClosed`, `sale-page.ts:194`), which becomes false for CF. What to do then is with the accountant (`pending.md`, "V344: credit notes and voids of a CF sale").
- **Note form:** opened on a CF sale by its address, it shows the same text and no form.

### 4.5 The search word (R-90)

The search matches an entry's label or its keywords, which are texts (`ui/sidenav.ts:670-685`). "ajustes de facturas" is added to `web.menu.keywords.creditDebitNotes` (`web/projects/web/i18n/es.json:113`). No code changes. The term goes into `docs/domain/glossary.md:637` first.

### 4.6 Translation keys

- **New in `sales`:** `counter.leave.{title,message,confirm,stay,busy}`, `counter.receiver`, `counter.subtotal`, `counter.finalConsumer.{hint,overLimit,identify,request,requestNote,askSales}`, `counter.notes`, `page.finalConsumer.{noNote,windowClosed}`, `noteForm.finalConsumer`.
- **Changed in `sales`:** `counter.creditNote`; `noteForm.{sale,chooseCustomer,noSales,saleNotOffered}`, which speak only of credit sales.
- **Changed in `web`:** `menu.keywords.creditDebitNotes`.

## 5. Stages

Each ends green on `scripts/verify.sh --e2e`. No seed count moves.

**Stage 1, the guard.** The two pieces, `app.config.ts`, the shell, the company dialog, the counter; `components.md` and `patterns.md` of the design system.

| TC | Checks | Layer |
|---|---|---|
| (specs) | `page-leave.spec.ts`, `leave-guard.spec.ts`: the order of 4.1, `release()`, a query change does not ask | unit |
| TC-SAL-003-97 | Menu link and Back with a ticket: staying keeps it, and a second Back still works; discarding leaves; an empty ticket asks nothing | e2e |
| TC-SAL-003-98 | Reloading with a ticket brings the browser's prompt | e2e |
| TC-SAL-003-99 | While `POST /sales` is held (`page.route`), leaving is refused; after the answer it is free | e2e |
| TC-AUTH-003-09 | Sign-out with a ticket: one dialog with the warning; cancelling keeps the ticket | e2e |
| TC-AUTH-002-13 | The session expires with a ticket: sign-in with no question | e2e |
| TC-AUTH-020-18 | The switch: warning line, refused while busy, `release()` before the reload, also in another tab | unit |

**Stage 2, the payment panel.** Sections 4.2 and the credit text of 4.3.

| TC | Checks | Layer |
|---|---|---|
| TC-SAL-003-100 | Receiver and subtotal, for CF, a NIT, a CUI and an associate with a discount | e2e |
| TC-SAL-003-101 | CF at Q2,500.00: warned, not sent; choosing a customer clears it. The request link shows for `VENTAS_AUX`, not for `CAJERO` | e2e |
| TC-SAL-003-55 (changed) | Also asserts the new credit text (`sales.price-override.spec.ts:148`) | e2e |

**Stage 3, the notes.** Sections 4.3 (link and picker), 4.4 and 4.5.

| TC | Checks | Layer |
|---|---|---|
| (spec) | `sale-note-rules.spec.ts`: a CF sale is offered no note; its fixtures gain `receiver` | unit |
| TC-SAL-002-20 | A CF sale's page as cashier and as finance manager: no note button, the text with the date | e2e |
| TC-SAL-002-21 | The store supervisor voids a cash CF sale of an open session; the button is absent once it is closed, and on a card sale | e2e |
| TC-SAL-036-50 | From the counter to the form, a customer's cash sale chosen, the refund forms shown, "Volver a Punto de venta" | e2e |
| TC-SAL-036-51 | The form opened on a CF sale shows the text and no form | e2e |
| UC-AUTH-004 search (changed) | "ajustes de facturas" finds `credit-debit-notes` (`menu.rail.spec.ts:178`) | e2e |

Specs to run and watch in stage 1, since they put lines in a ticket: `sales.counter`, `sales.price-override`, `sales.mixed-payment`, `sales.cash`, `auth.cashier-menu`.

## 6. Dependencies on T-REF and other tracks

Checked against `T-REF.md`.

| Point | What T-TILL needs |
|---|---|
| The server refuses a CF credit note | T-REF stage 1: `SAL_SALE_NOTE_NOT_ALLOWED` with reason `FINAL_CONSUMER`, as the debit note answers today (`SaleNoteService.kt:552`); its text exists. Stage 3 merges after it |
| The supervisor's void | T-REF stage 1 adds `sale.void_till` and its check. The sale page needs to know the session is open: if `SaleResponse` does not say so, T-REF adds it. Stage 3 waits for T-REF stage 1 |
| The void's new term (R-76) | T-REF stage 3 keeps `voidableUntil` at the sale's month end for CF (`dteCancellationDeadline(saleDate, finalConsumer)`) |
| Shared files | `sale-page.ts`, `sale-note-rules.ts`, `sale-note-form-page.ts`, the sales `es.json`. T-REF stages 5 and 6 rebase onto T-TILL stage 3; stages 1 and 2 wait for nothing |
| TC ids | T-TILL takes TC-SAL-002-20 to 29, TC-SAL-003-97 to 109 and TC-SAL-036-50 to 59 |

The serial core is not touched.

## 7 and 8. Conflicts and reversed answers

None new. #68 stays open for the accountant on the void's term for CF.

## 9. Taken provisionally

1. A chosen customer with no lines is not an open ticket.
2. Sign-out and company switch show one dialog with a warning line, not two dialogs.
3. Another tab's company switch discards the ticket without asking.
4. An expired session loses the ticket, as today; nothing is stored in the browser.
5. The router setting `computed` applies to the whole app.
6. At the CF limit "Emitir factura" is disabled, while "Nueva factura" only warns.
7. The CF hint shows on every CF sale at payment, with no question to answer.
8. The customer request opens in a new tab.
9. The note form's picker gains cash sales here instead of waiting for N-107.
10. The credit text follows BR-SAL-046, which is Draft on R-33.

## 10. What the user decides

Nothing beyond approving this list.

## 11. V344 parity notes

- V344 links to its notes module with a button beside the cashier's name (L19640); ours is in the page header.
- V344 blocks a CF sale from Q2,500.00 only on the final press (L20224), and a CF note only inside its notes module (L41658); ours says both earlier.
