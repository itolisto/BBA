import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { StockOpeningResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  KeyValueComponent,
  ReasonComponent,
  type KeyValueItem,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { OPENING_TONE, REASON_LENGTH } from './opening-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; opening: StockOpeningResponse };

/**
 * An opening load's page (UC-INV-020): its data (branch, cut date, counter account, cost centre, source, who recorded it), its
 * lines with the value per unit, its entry (and the reversal of a voided one) linked to the journal for who reads it, and the void's
 * facts. "Anular carga" (UC-INV-022) for who holds `stock_opening.void`: shown disabled, with the reason in words, to the person
 * who recorded it (BR-APR-007); the confirmation asks a reason of one line and sends the version on screen as `If-Match`. A
 * refusal (a later movement, a closed month, a reconciled entry) is said in the dialog, and the page reloads.
 */
@Component({
  selector: 'bba-opening-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    ReasonComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.openingPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'inventory.openings.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (opening(); as o) {
          <bba-page-header
            [title]="o.number"
            [subtitle]="
              'inventory.openingPage.subtitle' | translate: { branch: o.branch.code + ' ' + o.branch.name, date: date(o.cutDate) }
            "
            [back]="back"
          >
            <div meta>
              <bba-status-tag data-testid="opening-status" [tone]="tone()" [label]="'inventory.openingStatus.' + o.status | translate" />
            </div>
            <div actions class="header-actions">
              @if (canVoid && o.status === 'CONTABILIZADA') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-opening"
                  [label]="'inventory.openingPage.void' | translate"
                  [disabled]="recordedByMe()"
                  (clicked)="voidOpening(o)"
                />
              }
            </div>
          </bba-page-header>

          @if (canVoid && o.status === 'CONTABILIZADA' && recordedByMe()) {
            <!-- UC-INV-022 E3 (BR-APR-007): whoever recorded the load cannot void it; said in words, never only in a tooltip. -->
            <bba-reason data-testid="void-barred" text="inventory.openingPage.voidBarred" />
          }
          @if (o.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'inventory.openingPage.voided'
                | translate: { date: instant(o.voidedAt ?? ''), name: o.voidedBy?.name ?? '', reason: o.voidReason ?? '' }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'inventory.openingPage.data' | translate">
              <bba-key-value data-testid="opening-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'inventory.openingPage.accounting' | translate">
              <dl class="facts">
                @if (o.entry; as entry) {
                  <div>
                    <dt class="text-caption">{{ 'inventory.openingPage.entry' | translate }}</dt>
                    <dd>
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', entry.id]"
                          [state]="origin.from()"
                          >{{ entry.number }}</a
                        >
                      } @else {
                        <span class="mono" data-testid="entry-number">{{ entry.number }}</span>
                      }
                    </dd>
                  </div>
                  @if (entry.reversalId && entry.reversalNumber) {
                    <div>
                      <dt class="text-caption">{{ 'inventory.openingPage.reversal' | translate }}</dt>
                      <dd>
                        @if (canJournal) {
                          <a
                            class="mono link"
                            data-testid="reversal-link"
                            [routerLink]="['/contabilidad/partidas', entry.reversalId]"
                            [state]="origin.from()"
                            >{{ entry.reversalNumber }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="reversal-number">{{ entry.reversalNumber }}</span>
                        }
                      </dd>
                    </div>
                  }
                }
                <div>
                  <dt class="text-caption">{{ 'inventory.openings.total' | translate }}</dt>
                  <dd class="amount" data-testid="opening-total">{{ money(o.total) }}</dd>
                </div>
              </dl>
            </bba-card>
          </div>

          <bba-table data-testid="opening-lines" [label]="'inventory.openingPage.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">#</th>
                <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'inventory.openingPage.unitCost' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (line of o.lines; track line.lineNo) {
                <tr data-testid="opening-line" [attr.data-product]="line.product.code">
                  <td class="num">{{ line.lineNo }}</td>
                  <th scope="row" class="item">
                    @if (canProducts) {
                      <a class="link" [routerLink]="['/inventario/articulos', line.product.id]" [state]="origin.from()"
                        ><span class="mono">{{ line.product.code }}</span> {{ line.product.name }}</a
                      >
                    } @else {
                      <span class="mono">{{ line.product.code }}</span> {{ line.product.name }}
                    }
                  </th>
                  <td class="num cell-nowrap">
                    {{ quantity(line.quantity) }} <span class="unit">{{ line.product.unit }}</span>
                  </td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.unitCost) }}</td>
                  <td class="num cell-nowrap">{{ money(line.value) }}</td>
                </tr>
              }
            </tbody>
            <tfoot>
              <tr>
                <th scope="row" colspan="4" class="num">{{ 'inventory.openings.total' | translate }}</th>
                <td class="num cell-nowrap amount">{{ money(o.total) }}</td>
              </tr>
            </tfoot>
          </bba-table>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .item {
      font-weight: var(--font-weight-regular);
      min-width: 14rem;
    }
    .unit {
      color: var(--text-secondary);
    }
  `
})
export class OpeningPage {
  readonly id = input.required<string>();

  private readonly api = inject(InvApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly back = this.origin.back({
    url: '/inventario/carga-inicial',
    label: this.translate.instant('inventory.openings.title') as string
  });
  protected readonly canProducts = this.session.can('product.read');

  protected readonly canVoid = this.session.can('stock_opening.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly opening = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.opening : null;
  });
  protected readonly tone = computed(() => {
    const o = this.opening();
    return o ? (OPENING_TONE[o.status] ?? 'neutral') : 'neutral';
  });
  /** BR-APR-007 (UC-INV-022 E3): whoever recorded the load cannot void it; the button shows disabled with the reason. */
  protected readonly recordedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.opening()?.createdBy?.id === me;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const o = this.opening()!;
    return [
      { label: this.t('openings.branch'), value: `${o.branch.code} ${o.branch.name}` },
      { label: this.t('openings.cutDate'), value: formatDate(o.cutDate) },
      { label: this.t('openings.counterAccount'), value: `${o.counterAccount.code} ${o.counterAccount.name}` },
      { label: this.t('openingPage.costCenter'), value: o.costCenter ? `${o.costCenter.code} ${o.costCenter.name}` : null },
      { label: this.t('openingPage.source'), value: this.t(`openingSource.${o.source}`) },
      { label: this.t('openings.lines'), value: String(o.lineCount) },
      {
        label: this.t('openingPage.recorded'),
        value: this.t('openingPage.recordedBy', { name: o.createdBy?.name ?? '', at: formatInstant(o.createdAt) })
      }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const opening = await firstValueFrom(this.api.getStockOpening({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', opening });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** "Anular carga" (UC-INV-022): a reason of one line, then the void with the version on screen. */
  protected async voidOpening(o: StockOpeningResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.openingPage.confirm.title',
        message: 'inventory.openingPage.confirm.message',
        warning: 'inventory.openingPage.confirm.warning',
        params: { number: o.number, entry: o.entry?.number ?? '', date: formatDate(o.cutDate) },
        tone: 'warn',
        confirmLabel: 'inventory.openingPage.confirm.confirm',
        icon: 'block',
        reason: { label: 'inventory.openingPage.confirm.reason', maxLength: REASON_LENGTH, singleLine: true },
        // BR-TRE-013: a void refused because the entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        refresh: () => this.reload(),
        action: (reason) =>
          firstValueFrom(this.api.voidStockOpening({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } }, { reason }))
      })
    );
    // A refusal was said in the dialog (a 412, a later movement, a closed month): the page shows what is stored now. After a
    // success the confirmation has already read it.
    if (done) this.toast.success('inventory.openingPage.voidedToast', { number: o.number });
    else await this.reload();
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
