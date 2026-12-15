import { ChangeDetectionStrategy, Component, DestroyRef, type Signal, effect, inject, input, signal, untracked } from '@angular/core';
import type { AvailabilityItem } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { RepApi } from '@bba/api/rep';
import { SessionStore } from '@bba/core';
import { StatusTagComponent, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  HINT_TONES,
  type HintInput,
  type LineHint,
  MAX_HINT_LINES,
  cellParam,
  draftLineParam,
  hintOf,
  periodOf,
  shownState,
  yearAsked
} from './budget-hint-rules';

/** How long the hint waits after the last change before it asks (the form is typed in, not clicked). */
const DEBOUNCE_MS = 400;

type Cell = { accountId: string; costCenterId: string | null; businessLineId: string | null };

/**
 * The hints of a document's lines (BR-REP-034, ADR-0029), by line index: one request pair per change of the document, never one per
 * line. Called in an injection context (a component's field), it reads [source] reactively and, after a short pause, asks UC-PUR-033
 * for the cells of the draft lines (`purchase_order.create` or `supplier_invoice.post`) and UC-REP-040 for the cells with an account
 * (`budget_availability.read` or `budget.read`). Without the second permission it asks nothing. Loading is silent (the last hints stay
 * until the new ones come), an error is quiet (no hint), and a year with no version in force shows nothing. A failure never blocks
 * the document: nothing here is stored or refuses anything.
 */
export function budgetHints(source: () => HintInput | null): Signal<ReadonlyMap<number, LineHint>> {
  const purchasing = inject(PurApi);
  const reporting = inject(RepApi);
  const session = inject(SessionStore);
  const destroy = inject(DestroyRef);
  const hints = signal<ReadonlyMap<number, LineHint>>(new Map());
  const today = todayInGuatemala();
  let timer: ReturnType<typeof setTimeout> | null = null;
  let run = 0;
  destroy.onDestroy(() => {
    if (timer) clearTimeout(timer);
    run++;
  });

  const permitted = () => session.can('budget_availability.read') || session.can('budget.read');
  const canDraft = () => session.can('purchase_order.create') || session.can('supplier_invoice.post');

  async function ask(input: HintInput, mine: number): Promise<void> {
    const period = periodOf(input.date);
    if (!period || !yearAsked(period.year, today)) {
      hints.set(new Map());
      return;
    }
    try {
      // The draft lines' cells first, as the posting would resolve them (UC-PUR-033), one call for the distinct lines.
      const params = input.lines.map((line) => (canDraft() ? draftLineParam(line) : null));
      const distinct = [...new Set(params.filter((param): param is string => param !== null))].slice(0, MAX_HINT_LINES);
      const resolved = new Map<string, Cell | null>();
      if (distinct.length > 0) {
        const answer = await firstValueFrom(
          purchasing.listBudgetCells({
            query: {
              line: distinct,
              ...(input.costCenterId ? { costCenterId: input.costCenterId } : {}),
              ...(input.businessLineId ? { businessLineId: input.businessLineId } : {})
            }
          })
        );
        if (mine !== run) return;
        answer.items.forEach((item, index) => {
          const account = item.cell.account;
          resolved.set(
            distinct[index],
            account
              ? {
                  accountId: account.id,
                  costCenterId: item.cell.costCenter?.id ?? null,
                  businessLineId: item.cell.businessLine?.id ?? null
                }
              : null
          );
        });
      }
      // Then the figures of the cells that have an account (UC-REP-040).
      const asked: { index: number; cell: Cell; amount: number | null }[] = [];
      input.lines.forEach((line, index) => {
        const param = params[index];
        const cell: Cell | null = param
          ? (resolved.get(param) ?? null)
          : line.cell?.accountId
            ? {
                accountId: line.cell.accountId,
                costCenterId: line.cell.costCenterId ?? null,
                businessLineId: line.cell.businessLineId ?? null
              }
            : null;
        if (cell && asked.length < MAX_HINT_LINES) asked.push({ index, cell, amount: line.amount });
      });
      if (asked.length === 0) {
        hints.set(new Map());
        return;
      }
      const answer = await firstValueFrom(
        reporting.getBudgetAvailability({
          query: {
            year: period.year,
            month: period.month,
            cell: asked.map((item) => cellParam(item.cell, item.amount)),
            ...(input.document ? { documentType: input.document.type, documentId: input.document.id } : {})
          }
        })
      );
      if (mine !== run) return;
      const next = new Map<number, LineHint>();
      answer.items.forEach((item: AvailabilityItem, position) => {
        const hint = hintOf(item);
        if (hint) next.set(asked[position].index, hint);
      });
      hints.set(next);
    } catch {
      // A hint is only a help: a failure leaves the line with none (the document saves and posts as ever).
      if (mine === run) hints.set(new Map());
    }
  }

  effect(() => {
    const input = permitted() ? source() : null;
    untracked(() => {
      if (timer) clearTimeout(timer);
      const mine = ++run;
      if (!input || input.lines.length === 0) {
        hints.set(new Map());
        return;
      }
      timer = setTimeout(() => void ask(input, mine), DEBOUNCE_MS);
    });
  });

  return hints.asReadonly();
}

/**
 * One line's hint (BR-REP-034): "Disponible Q ..." with the state of the cell, what the line would leave when it has an amount, and
 * a notice when the line would take the cell below zero or to the year's threshold. It shows nothing for a line with no hint.
 */
@Component({
  selector: 'bba-budget-hint',
  imports: [StatusTagComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (hint(); as value) {
      <div class="hint" data-testid="budget-hint" [attr.data-warning]="value.warning" [attr.data-state]="value.state">
        <span class="figure">
          {{ 'widgets.budgetHint.available' | translate }} <strong data-testid="budget-available">Q {{ money(value.available) }}</strong>
        </span>
        <bba-status-tag data-testid="budget-state" [tone]="tone(value)" [label]="'widgets.budgetHint.state.' + shown(value) | translate" />
        @if (value.availableAfter !== null) {
          <span class="after text-secondary" data-testid="budget-after">
            {{ 'widgets.budgetHint.after' | translate: { amount: money(value.availableAfter) } }}
          </span>
        }
        @if (value.warning; as warning) {
          <span class="notice" role="status" data-testid="budget-warning">{{ 'widgets.budgetHint.warning.' + warning | translate }}</span>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .hint {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-1) var(--space-2);
      font-size: var(--font-size-caption);
    }
    .figure,
    .after {
      white-space: nowrap;
      font-variant-numeric: tabular-nums;
    }
    .notice {
      flex: 1 1 100%;
      color: var(--warning);
      font-weight: var(--font-weight-semibold);
    }
    .hint[data-warning='OVERDRAWN'] .notice {
      color: var(--danger);
    }
  `
})
export class BudgetHintComponent {
  readonly hint = input<LineHint | null | undefined>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected shown(hint: LineHint): string {
    return shownState(hint);
  }

  protected tone(hint: LineHint) {
    return HINT_TONES[shownState(hint)];
  }
}
