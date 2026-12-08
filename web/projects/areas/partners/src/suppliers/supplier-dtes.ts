import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DteRowResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  type StatusTone,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: DteRowResponse[]; hasNext: boolean; page: number };

/** A screenful of rows; the rest are a page away. */
const SIZE = 50;

/** The tones of the integrations area's received-DTE states (components.md, "Status tone table"), restated: areas never import each other. */
const ROW_TONE: Readonly<Record<DteRowResponse['status'], StatusTone>> = {
  LISTA: 'info',
  CON_OC: 'info',
  EXCEPCION: 'warning',
  BLOQUEADA: 'danger',
  DUPLICADA: 'neutral',
  ANULADA_SAT: 'danger',
  REGISTRADA: 'success',
  DESCARTADA: 'neutral'
};

/**
 * The tab "DTE SAT recibidos" of a LOCAL supplier's page, for `dte_import.read` (UC-SUP-002 A5, UC-INT-008; V231 L27109): the
 * DTEs SAT received from the supplier's NIT across every imported batch, newest first, over the last year (the API's default),
 * each with the state UC-INT-003's analysis gives it and the invoice it was recorded as (a link with `supplier_invoice.read`). The
 * note says a linked DTE is already recorded and that balances are paid through Tesorería. `partners` cannot read `integrations`,
 * so the web composes the tab from the shared client.
 */
@Component({
  selector: 'bba-supplier-dtes',
  imports: [
    RouterLink,
    BannerComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card data-testid="dtes-section" [heading]="'partners.dtes.title' | translate">
      <bba-banner tone="info" data-testid="dtes-note">{{ 'partners.dtes.note' | translate }}</bba-banner>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'partners.dtes.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).items.length === 0 && $any(load()).page === 1) {
            <bba-empty-state data-testid="no-dtes" icon="receipt_long" [title]="'partners.dtes.none' | translate" />
          } @else {
            <bba-table
              data-testid="dtes"
              [label]="'partners.dtes.title' | translate"
              [paged]="true"
              [page]="$any(load()).page"
              [hasNext]="$any(load()).hasNext"
              (pageChange)="reload($event)"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'partners.dtes.date' | translate }}</th>
                  <th scope="col">{{ 'partners.dtes.number' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.dtes.total' | translate }}</th>
                  <th scope="col">{{ 'partners.dtes.status' | translate }}</th>
                  <th scope="col">{{ 'partners.dtes.link' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of $any(load()).items; track row.id) {
                  <tr data-testid="dte-row" [attr.data-status]="row.status">
                    <td class="cell-nowrap">{{ day(row.issueDate) }}</td>
                    <th scope="row" class="mono">{{ row.series }} · {{ row.number }}</th>
                    <td class="num cell-nowrap">{{ amount(row) }}</td>
                    <td>
                      <bba-status-tag [tone]="tone(row.status)" [label]="'partners.dtes.statuses.' + row.status | translate" />
                    </td>
                    <td>
                      @if (row.invoice; as invoice) {
                        @if (canInvoices) {
                          <a class="mono link" data-testid="dte-invoice" [routerLink]="['/compras/facturas', invoice.id]">{{
                            invoice.number
                          }}</a>
                        } @else {
                          <span class="mono">{{ invoice.number }}</span>
                        }
                      } @else if (row.status === 'REGISTRADA') {
                        {{ 'partners.dtes.recorded' | translate }}
                      } @else {
                        —
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    bba-banner {
      display: block;
      margin-bottom: var(--space-3);
    }
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class SupplierDtes {
  /** The supplier's NIT, normalised (BR-SUP-007). */
  readonly nit = input.required<string>();

  private readonly api = inject(IntApi);
  private readonly session = inject(SessionStore);

  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  constructor() {
    effect(() => {
      this.nit();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: DteRowResponse['status']): StatusTone {
    return ROW_TONE[status] ?? 'neutral';
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected amount(row: DteRowResponse): string {
    return `${row.currency === 'GTQ' ? 'Q' : `${row.currency} `}${formatMoney(row.total)}`;
  }

  protected async reload(page = 1): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listReceivedDtes({ query: { nit: this.nit(), page, size: SIZE } }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext, page });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
