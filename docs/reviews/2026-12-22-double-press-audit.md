# Double-press audit (2026-12-22)

Asked by the user on 2026-12-22: after a person triggers a create, update or delete, its button must stay disabled so it cannot be pressed twice by mistake. This is the audit; no product code was changed. Every call, with its handler, lock and rating, is in `docs/reviews/2026-12-22-double-press-audit.csv` (ids below are its rows).

## Result

**No ordinary double click was found to create a second record.** Of the 428 calls that write (380 of the API's 382 write operations; the web calls no other), 411 lock in their handler or run inside the shared confirmation, 9 lock late, 3 rely on the disabled button alone and 5 have no lock (4 file-upload calls and the automatic check of an invitation link).

- **High: 2.** Both create a duplicate, by another route: the server saves, its answer is lost, and pressing save again is a new request.
- **Medium: 17.** The repeat is refused or confusing, never a second posting.
- **Low: 159.** 114 of them are one pattern: the old button stays pressable until the page has read its data again.
- **OK: 250.**

By area (High / Medium / Low / OK): sales 2/5/26/24, partners 0/0/12/17, purchasing 0/0/19/52, treasury 0/0/13/22, payroll 0/6/32/36, association 0/0/15/25, inventory 0/2/12/13, integrations 0/2/3/0, reporting 0/1/7/13, ledger 0/0/1/17, assets 0/0/7/4, org 0/0/6/7, auth 0/0/1/8, shell 0/1/0/11, shared widgets 0/0/5/0, core 0/0/0/1.

## Method and limits

- A script listed every call of a generated write operation under `web/projects`; four reviewers read the handler, its template and its callers for each one. Coverage was checked by id: 428 of 428.
- Severity. High: a repeat can create money, stock, a document or a second record. Medium: a confusing error, or a lost or refused change. Low: only looks pressable, needs a whole second confirmation and is then refused, or saves nothing.
- Five cases were tried in a browser on a throwaway stack (next section). **Everything else comes from reading code.** What the server answers to a repeat was checked in the backend or the use cases only where the row's note depends on it.

## Tried in the browser

1. **Double click on save, new quote** (A068, a page with no confirmation): one request, one quote.
2. **The same page, pressed on every browser task until it went away** (6,541 presses): the button was enabled for the first press only; one request, one quote.
3. **Extra service, first answer lost, saved again** (A037): two requests with different keys, **two records**.
4. **Cash shortage repayment, first answer lost, saved again** (A047): two requests with different keys, **two repayments**.
5. **Counter sale, "Emitir" pressed twice while the customer's account is looked up** (A054): two requests with the same key, one sale; the screen shows "La solicitud anterior todavía se está procesando." although the sale was issued.

Also seen in that run: a double click on the review of a cash close opens **two** dialogs when the settings read is slow (A048).

**Correction to the plan.** The plan's first scan named about 15 create pages that unlock before the next screen opens as the main gap. The code does that (29 calls), but cases 1 and 2 show no press fits in: the next page belongs to the area already loaded, so the old form is gone first. It would become real if one of those pages were loaded on demand. They are Low, worth closing because nothing else protects them.

## High

- **A047, cash shortage repayment** (`areas/sales/src/cash/repayment-dialog.ts:298`). Every failure renews the request key, a lost answer included. The only limit is what the cashier still owes.
- **A037, extra service of a contract** (`areas/sales/src/billing/extra-dialog.ts:223`). Every failure but `IDEMPOTENCY_IN_PROGRESS` renews the key.

Most other creates renew only after a 4xx that is not `IDEMPOTENCY_IN_PROGRESS`, so a retry gets the first answer back.

## Medium

- **Key renewed after a lost answer, and the server refuses the retry** although the first try worked: batch generation (A039), opening a cash session (A046), a new terminal (A051). Importing received DTEs (D023) makes a second, empty batch.
- **Data read before the dialog opens, with no lock,** so two presses stack two dialogs: cash close review (A048), payroll changes (C068, C070, C080), lot payment (C102). Saving in the one left over is refused.
- **Locked late:** the counter sale (A054); the DTE map and the opening stock (D025, D035), where two quick Enters can stack two confirmations (inferred).
- **Unlocked before the fresh data arrives,** so a second press shows a version conflict after a success: advance cut (C094, C095), a product's review note (D048).
- **Two steps, the second fails:** applying a budget simulation (D096) and accepting an invitation (D113). The retry is refused because the first step was already done. Not a double press, but the same confusion.

## Low, by pattern

- **Stale until the reload ends (114 calls).** After a confirmation closes, "Aprobar", "Anular" and the like stay pressable on the old record. A repeat needs a second confirmation and is then refused, or sets the same value again.
- **Unlocked before navigating (29 calls).** See the correction above.
- **Button only, no check in the handler:** an import's reviewed tick (B031), clearing an expected date (B094), the price preview (D040).
- **File pickers with no lock:** invoice supports (B020, B021, D119, D120). `bba-file-upload` has no `disabled` input.
- **Actions that save nothing:** several downloads and prints check nothing in the handler; the worst result is two files or two tabs.

## Recommended fix

1. **Request keys (both High, and A039, A046, A051, D023).** One method on `IdempotencyKey` (`web/projects/core`) decides after a failure whether to renew: only a 4xx other than `IDEMPOTENCY_IN_PROGRESS`. Use it everywhere a key is renewed on failure. Include the calls that make a new key per press (B098, B102) and six creates that also renew on `IDEMPOTENCY_IN_PROGRESS` (exchange rate, sub-account, user, profile, establishment, dimension value).
2. **One shared lock** in `core`: locks on the first press, refuses a second one while it runs, and unlocks on failure or once the awaited reload or navigation ends. Use it for the Medium cases, the button-only cases and the 29 calls that navigate.
3. **The 114 stale buttons,** through the same lock around "confirm, then reload". Low risk each, but this is the case the user described.
4. **`disabled` on `bba-file-upload`,** used by the invoice supports.
5. **A check in `scripts/verify.sh`** that fails on a write call with no lock and on a key renewed by hand after a failure, and the rule in the `design-system` and `add-screen` skills.

No server change is needed for any of these.

Approved by the user on 2026-12-22, every rating included (GEN-10). One case was added while designing it: about 20 forms renew the key whenever the body changed, so a lost answer followed by an edited save is a second request too. With the key kept while the outcome is unknown, the server answers `IDEMPOTENCY_KEY_REUSED` if the first one was stored and accepts the edited one if it was not.

## Built (stage 2, 2026-12-22)

- **All 178 rows that were not OK are fixed,** with the rule of GEN-10: `ActionLock` and `runFromTrigger` (`core`), `refresh` on the confirmation and `disabled` on the file picker (`ui`); `states.md`, "Write buttons".
- **The audit missed one pattern.** A form dialog that saves and closes while its page reads again leaves the old buttons pressable, as the 114 do; the reviewers rated it Low in some areas and OK in others. About 60 more openers were found and fixed.
- **Request keys never change after a failure,** instead of the rule proposed above ("only a 4xx"): that rule still took a new key when a retry after a lost answer was refused for another reason. One exception, a sale's void answering `SAL_FEL_CANCEL_REFUSED`, whose first step is already stored.
- **Kept by** `web/scripts/write-lock-check.mjs`, a step of `verify.sh`: a write with no lock, a confirmation without `refresh`, a dialog and its reload outside a lock, a key renewed after a failure. It matches text: it does not see a lock released too early or taken too late.
- **Limit:** a form closed after a lost answer and filled again is a new request.

## Found on the way, not part of this audit

- After a version conflict, nine payroll dialogs take the version the server names and stay open, so the next save goes through without asking (decision GEN-9). Read again on 2026-12-22, they are three cases, not one:
  - The version is the record's own, so the save overwrites the other person's change: an attendance row (C044), the payroll settings (C093), a monthly entry (C099).
  - The version is the whole period's or run's, so the other change is often another employee's and nothing is overwritten: novelties (C046), a run's deductions (C096) and ISR (C097).
  - A decision or an action, which has nothing to overwrite but is taken again on data the person has not seen: a held case's answer (C056), a pay change's approval (C061), a post assignment (C083).
- `areas/association/src/members/member-dialog.ts:203`: if the read after a conflict fails, the dialog stays locked.
- `areas/payroll/src/cases/case-actions.ts:30`: one release key serves every held case, so after a lost answer, releasing another case may be refused (inferred).
- Closing an association receipt with Escape skips the page's reload (C009, C011).
