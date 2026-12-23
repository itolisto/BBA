import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { TransferDetailResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  TableComponent,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { TRANSFER_TONE, transferBarred } from '../inventory-rules';
import { TransferDecisions } from './transfer-decisions';
import { transferTimeline } from './transfer-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; transfer: TransferDetailResponse };

/**
 * A transfer's page, "Traslado TRA-…" (UC-INV-044): its data, every line (product, quantity and, once completed for who holds
 * `stock_cost.read`, the value moved) and the approval round (`bba-stepper`). On a pending transfer "Autorizar" and "Rechazar"
 * follow the list's rule (UC-INV-008): `stock_transfer.approve`, disabled with the reason for its requester (BR-APR-002). Light, like the rest of
 * Inventarios (UX-40).
 */
@Component({
  selector: 'bba-transfer-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    StepperComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  providers: [TransferDecisions],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.transferPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'inventory.transfers.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'inventory.transferPage.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (transfer(); as t) {
          <bba-page-header
            [title]="'inventory.transferPage.title' | translate: { number: t.number }"
            [subtitle]="
              'inventory.transferPage.subtitle'
                | translate
                  : {
                      origin: t.origin.code + ' ' + t.origin.name,
                      destination: t.destination.code + ' ' + t.destination.name,
                      date: date(t.requestedOn)
                    }
            "
          >
            <div meta>
              <bba-status-tag data-testid="transfer-status" [tone]="tone()" [label]="'inventory.transferStatus.' + t.status | translate" />
            </div>
            <div actions class="header-actions">
              <bba-button variant="text" icon="arrow_back" [label]="'inventory.transferPage.back' | translate" (clicked)="back()" />
              @if (canDecide && t.status === 'PENDIENTE') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="close"
                  data-testid="reject"
                  [label]="'inventory.transfers.reject' | translate"
                  [disabled]="barred() || decisions.acting() !== null"
                  (clicked)="reject(t)"
                />
                <bba-button
                  variant="filled"
                  icon="check"
                  data-testid="approve"
                  [label]="'inventory.transfers.approve' | translate"
                  [disabled]="barred()"
                  [loading]="decisions.acting() === t.id"
                  (clicked)="approve(t)"
                />
              }
            </div>
          </bba-page-header>

          @if (canDecide && t.status === 'PENDIENTE' && barred()) {
            <!-- BR-APR-002: said in words, never only in a tooltip. -->
            <p class="text-secondary note" data-testid="barred">{{ 'inventory.transfers.barred' | translate }}</p>
          }
          @if (t.status === 'RECHAZADO') {
            <bba-banner tone="danger" data-testid="rejected-note">{{
              'inventory.transferPage.rejected'
                | translate
                  : {
                      name: t.decidedBy?.name ?? ('inventory.transfers.unknownUser' | translate),
                      at: instant(t.decidedAt),
                      reason: t.rejectionReason ?? ''
                    }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'inventory.transferPage.data' | translate">
              <bba-key-value data-testid="transfer-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'inventory.transferPage.round' | translate">
              <bba-stepper data-testid="timeline" [label]="'inventory.transferPage.round' | translate" [steps]="timeline()" />
            </bba-card>
          </div>

          <bba-table data-testid="transfer-lines" [label]="'inventory.transferPage.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">#</th>
                <th scope="col">{{ 'inventory.common.code' | translate }}</th>
                <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                @if (costs) {
                  <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (line of t.lines; track line.lineNo) {
                <tr data-testid="transfer-line" [attr.data-product]="line.product.code">
                  <td class="num">{{ line.lineNo }}</td>
                  <td class="mono cell-nowrap">{{ line.product.code }}</td>
                  <th scope="row" class="item">{{ line.product.name }}</th>
                  <td class="num cell-nowrap">
                    {{ quantity(line.quantity) }} <span class="unit">{{ line.product.unit }}</span>
                  </td>
                  @if (costs) {
                    <td class="num cell-nowrap" data-testid="line-value">{{ money(line.value) }}</td>
                  }
                </tr>
              }
            </tbody>
            @if (costs && t.status === 'COMPLETADO') {
              <tfoot>
                <tr>
                  <th scope="row" colspan="4" class="num">{{ 'inventory.transferPage.total' | translate }}</th>
                  <td class="num cell-nowrap" data-testid="transfer-total">{{ money(t.value) }}</td>
                </tr>
              </tfoot>
            }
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
      grid-template-columns: repeat(auto-fill, minmax(min(24rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .item {
      font-weight: var(--font-weight-regular);
      min-width: 12rem;
    }
    .unit {
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
  `
})
export class TransferPage {
  readonly id = input.required<string>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly decisions = inject(TransferDecisions);
  protected readonly session = inject(SessionStore);

  protected readonly canDecide = this.session.can('stock_transfer.approve');
  protected readonly costs = this.session.can('stock_cost.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly transfer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.transfer : null;
  });
  protected readonly tone = computed(() => {
    const t = this.transfer();
    return t ? (TRANSFER_TONE[t.status] ?? 'neutral') : 'neutral';
  });
  protected readonly barred = computed(() => {
    const t = this.transfer();
    return !!t && transferBarred(t, this.session.me()?.user.id ?? null) !== null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const t = this.transfer()!;
    const items: KeyValueItem[] = [
      { label: this.t('transfer.origin'), value: `${t.origin.code} ${t.origin.name}` },
      { label: this.t('transfer.destination'), value: `${t.destination.code} ${t.destination.name}` },
      { label: this.t('transfers.requested'), value: formatDate(t.requestedOn) },
      { label: this.t('transferPage.lineCount'), value: String(t.lineCount) },
      {
        label: this.t('transferPage.requestedBy'),
        value: this.t('transferPage.by', {
          name: t.requestedBy.name ?? this.t('transfers.unknownUser'),
          at: formatInstant(t.createdAt)
        })
      }
    ];
    if (t.completedOn) items.push({ label: this.t('transferPage.completedOn'), value: formatDate(t.completedOn) });
    return items;
  });

  protected readonly timeline = computed<StepperStep[]>(() => {
    const t = this.transfer();
    if (!t) return [];
    return transferTimeline(t, {
      requested: this.t('transferPage.stepRequested'),
      approval: this.t('transferPage.stepApproval'),
      by: (name, at) => this.t('transferPage.by', { name: name ?? this.t('transfers.unknownUser'), at: at ? formatInstant(at) : '' }),
      waiting: this.t('transferPage.waiting')
    });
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

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected back(): void {
    void this.router.navigate(['/inventario/traslados']);
  }

  protected async approve(t: TransferDetailResponse): Promise<void> {
    await this.decisions.approve(t.id, () => this.reload());
  }

  protected async reject(t: TransferDetailResponse): Promise<void> {
    // A refusal was said in the dialog (a 412, decided meanwhile): the page shows what is stored now. After a success the
    // confirmation has already read it.
    if (!(await this.decisions.reject(t, () => this.reload()))) await this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const transfer = await firstValueFrom(this.api.getStockTransfer({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', transfer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
