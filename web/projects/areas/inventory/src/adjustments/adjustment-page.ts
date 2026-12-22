import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { StockAdjustmentLineResponse, StockAdjustmentResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  KeyValueComponent,
  ReasonComponent,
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
import { AdjustmentDecisions } from './adjustment-decisions';
import { ADJUSTMENT_TONE, adjustmentBarred, adjustmentTimeline, exitShort } from './adjustment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; adjustment: StockAdjustmentResponse };

/**
 * An adjustment's page, "Ajuste AJI-…" (UC-INV-031): its data, its lines (while pending, each product's stock at the branch now
 * and, for who may see values, its average and an exit's estimated value, an exit above the stock marked (A1); once applied, the
 * value each line moved), the approval round (`bba-stepper`) and, applied, its entry linked to the journal for who reads it. On a
 * pending adjustment "Aprobar" and "Rechazar" follow the list's rule (UC-INV-030): `stock_adjustment.approve`, disabled with the
 * reason for its requester (BR-APR-002). Light, like the module's other documents (UX-5).
 */
@Component({
  selector: 'bba-adjustment-page',
  imports: [
    RouterLink,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    ReasonComponent,
    StepperComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  providers: [AdjustmentDecisions],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.adjustmentPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'inventory.adjustments.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (adjustment(); as a) {
          <bba-page-header
            [title]="'inventory.adjustmentPage.title' | translate: { number: a.number }"
            [subtitle]="
              'inventory.adjustmentPage.subtitle'
                | translate
                  : {
                      reason: ('inventory.adjustmentReason.' + a.reason | translate),
                      branch: a.branch.code + ' ' + a.branch.name,
                      date: date(a.requestedOn)
                    }
            "
            [back]="back"
          >
            <div meta>
              <bba-status-tag
                data-testid="adjustment-status"
                [tone]="tone()"
                [label]="'inventory.adjustmentStatus.' + a.status | translate"
              />
            </div>
            <div actions class="header-actions">
              @if (canDecide && a.status === 'PENDIENTE') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="close"
                  data-testid="reject"
                  [label]="'inventory.adjustments.reject' | translate"
                  [disabled]="barred() || decisions.acting() !== null"
                  (clicked)="reject(a)"
                />
                <bba-button
                  variant="filled"
                  icon="check"
                  data-testid="approve"
                  [label]="'inventory.adjustments.approve' | translate"
                  [disabled]="barred()"
                  [loading]="decisions.acting() === a.id"
                  (clicked)="approve(a)"
                />
              }
            </div>
          </bba-page-header>

          @if (canDecide && a.status === 'PENDIENTE' && barred()) {
            <!-- UC-INV-033 E3, UC-INV-034 E4 (BR-APR-002): said in words, never only in a tooltip. -->
            <bba-reason data-testid="barred" text="inventory.adjustments.barred" />
          }
          @if (a.status === 'RECHAZADO') {
            <bba-banner tone="danger" data-testid="rejected-note">{{
              'inventory.adjustmentPage.rejected'
                | translate
                  : {
                      name: a.decidedBy?.name ?? ('inventory.adjustments.unknownUser' | translate),
                      at: instant(a.decidedAt ?? ''),
                      reason: a.rejectionReason ?? ''
                    }
            }}</bba-banner>
          }
          @if (shortLines() > 0) {
            <bba-banner tone="warning" data-testid="short-note">{{ 'inventory.adjustmentPage.shortNote' | translate }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'inventory.adjustmentPage.data' | translate">
              <bba-key-value data-testid="adjustment-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'inventory.adjustmentPage.round' | translate">
              <bba-stepper data-testid="timeline" [label]="'inventory.adjustmentPage.round' | translate" [steps]="timeline()" />
            </bba-card>
            @if (a.status === 'APLICADO') {
              <bba-card [heading]="'inventory.adjustmentPage.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'inventory.adjustmentPage.appliedOn' | translate }}</dt>
                    <dd>{{ a.appliedOn ? date(a.appliedOn) : '—' }}</dd>
                  </div>
                  <div>
                    <dt class="text-caption">{{ 'inventory.adjustmentPage.entry' | translate }}</dt>
                    <dd>
                      @if (a.entry; as entry) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', entry.id]"
                          [state]="origin.from()"
                          >{{ entry.number }}</a
                        >
                      } @else if (canJournal) {
                        <!-- UC-INV-033 A2: no value above zero, no entry. -->
                        <span class="text-secondary" data-testid="no-entry">{{ 'inventory.adjustmentPage.noEntry' | translate }}</span>
                      } @else {
                        <!-- UC-INV-030: the entry is null without journal.read. -->
                        <span class="text-secondary" data-testid="entry-hidden">{{
                          'inventory.adjustmentPage.entryHidden' | translate
                        }}</span>
                      }
                    </dd>
                  </div>
                  @if (a.canSeeValues) {
                    <div>
                      <dt class="text-caption">{{ 'inventory.adjustmentPage.valueIn' | translate }}</dt>
                      <dd class="amount" data-testid="value-in">{{ money(a.valueIn) }}</dd>
                    </div>
                    <div>
                      <dt class="text-caption">{{ 'inventory.adjustmentPage.valueOut' | translate }}</dt>
                      <dd class="amount" data-testid="value-out">{{ money(a.valueOut) }}</dd>
                    </div>
                  }
                </dl>
              </bba-card>
            }
          </div>

          <bba-table data-testid="adjustment-lines" [label]="'inventory.adjustmentPage.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">#</th>
                <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                <th scope="col">{{ 'inventory.adjustmentPage.direction' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                @if (pending()) {
                  <th scope="col" class="num">{{ 'inventory.adjustmentPage.available' | translate }}</th>
                  @if (a.canSeeValues) {
                    <th scope="col" class="num hide-xs">{{ 'inventory.adjustmentPage.averageCost' | translate }}</th>
                    <th scope="col" class="num">{{ 'inventory.adjustmentPage.estimated' | translate }}</th>
                  }
                } @else if (a.canSeeValues) {
                  <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (line of a.lines; track line.lineNo) {
                <tr
                  data-testid="adjustment-line"
                  [attr.data-product]="line.product.code"
                  [attr.data-direction]="line.direction"
                  [attr.data-short]="short(line)"
                >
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
                  <td>{{ 'inventory.adjustmentDirection.' + line.direction | translate }}</td>
                  <td class="num cell-nowrap">
                    {{ quantity(line.quantity) }} <span class="unit">{{ line.product.unit }}</span>
                  </td>
                  @if (pending()) {
                    <td class="num cell-nowrap" data-testid="line-available">
                      {{ line.available === null || line.available === undefined ? '—' : quantity(line.available) }}
                      @if (short(line)) {
                        <span class="short" data-testid="line-short"
                          ><mat-icon aria-hidden="true">warning</mat-icon>{{ 'inventory.adjustmentPage.shortLine' | translate }}</span
                        >
                      }
                    </td>
                    @if (a.canSeeValues) {
                      <td class="num cell-nowrap hide-xs" data-testid="line-average">{{ money(line.averageCost) }}</td>
                      <td class="num cell-nowrap" data-testid="line-estimated">
                        {{ line.direction === 'ENTRADA' ? (line.value === null ? '' : money(line.value)) : money(line.estimatedValue) }}
                        @if (line.direction === 'ENTRADA' && (line.value === null || line.value === undefined)) {
                          <span class="sub text-secondary">{{ 'inventory.adjustmentPage.valueByApprover' | translate }}</span>
                        }
                      </td>
                    }
                  } @else if (a.canSeeValues) {
                    <td class="num cell-nowrap" data-testid="line-value">{{ money(line.value) }}</td>
                  }
                </tr>
              }
            </tbody>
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
      min-width: 12rem;
    }
    .unit,
    .sub {
      font-size: var(--font-size-caption);
    }
    .unit {
      color: var(--text-secondary);
    }
    .sub,
    .short {
      display: block;
    }
    .short {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-1);
      font-size: var(--font-size-caption);
      color: var(--text-primary);
    }
    .short mat-icon {
      flex: none;
      width: var(--icon-sm);
      height: var(--icon-sm);
      font-size: var(--icon-sm);
      color: var(--warning);
    }
  `
})
export class AdjustmentPage {
  readonly id = input.required<string>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly decisions = inject(AdjustmentDecisions);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the user came from>": the list with its filters, the control centre, Por atender (UX-2). */
  protected readonly back = this.origin.back({
    url: '/inventario/ajustes',
    label: this.translate.instant('inventory.adjustments.title') as string
  });
  protected readonly canProducts = this.session.can('product.read');
  private readonly canSuppliers = this.session.can('supplier.read');

  protected readonly canDecide = this.session.can('stock_adjustment.approve');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly adjustment = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.adjustment : null;
  });
  protected readonly pending = computed(() => this.adjustment()?.status === 'PENDIENTE');
  protected readonly tone = computed(() => {
    const a = this.adjustment();
    return a ? (ADJUSTMENT_TONE[a.status] ?? 'neutral') : 'neutral';
  });
  protected readonly barred = computed(() => {
    const a = this.adjustment();
    return !!a && adjustmentBarred(a, this.session.me()?.user.id ?? null) !== null;
  });
  protected readonly shortLines = computed(() => {
    const a = this.adjustment();
    return a ? a.lines.filter((line) => exitShort(a.status, line)).length : 0;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const a = this.adjustment()!;
    const items: KeyValueItem[] = [
      { label: this.t('adjustments.branch'), value: `${a.branch.code} ${a.branch.name}` },
      { label: this.t('adjustmentPage.requestedOn'), value: formatDate(a.requestedOn) },
      { label: this.t('adjustments.reason'), value: this.t(`adjustmentReason.${a.reason}`) }
    ];
    if (a.supplier)
      items.push({
        label: this.t('adjustmentForm.supplier'),
        value: `${a.supplier.code} ${a.supplier.name}`,
        // The supplier's own record (INVENTORY-06), for who may read suppliers; the state lets its page come back here.
        link: this.canSuppliers
          ? { route: ['/socios/proveedores', a.supplier.id], state: this.origin.from(), testId: 'supplier-link' }
          : undefined
      });
    if (a.countReference) items.push({ label: this.t('adjustmentForm.countReference'), value: a.countReference, mono: true });
    if (a.consumptionAccount)
      items.push({
        label: this.t('adjustmentForm.consumptionAccount'),
        value: `${a.consumptionAccount.code} ${a.consumptionAccount.name}`
      });
    items.push(
      { label: this.t('adjustmentForm.costCenter'), value: a.costCenter ? `${a.costCenter.code} ${a.costCenter.name}` : null },
      { label: this.t('adjustmentForm.notes'), value: a.notes ?? null },
      { label: this.t('adjustments.lines'), value: String(a.lineCount) },
      {
        label: this.t('adjustmentPage.requested'),
        value: this.t('adjustmentPage.by', {
          name: a.requestedBy.name ?? this.t('adjustments.unknownUser'),
          at: formatInstant(a.createdAt)
        })
      }
    );
    return items;
  });

  protected readonly timeline = computed<StepperStep[]>(() => {
    const a = this.adjustment();
    if (!a) return [];
    return adjustmentTimeline(a, {
      requested: this.t('adjustmentPage.stepRequested'),
      approval: this.t('adjustmentPage.stepApproval'),
      by: (name, at) => this.t('adjustmentPage.by', { name: name ?? this.t('adjustments.unknownUser'), at: at ? formatInstant(at) : '' }),
      waiting: this.t('adjustmentPage.waiting')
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

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected short(line: StockAdjustmentLineResponse): boolean {
    const a = this.adjustment();
    return !!a && exitShort(a.status, line);
  }

  protected async approve(a: StockAdjustmentResponse): Promise<void> {
    await this.decisions.approve(a.id, () => this.reload());
  }

  protected async reject(a: StockAdjustmentResponse): Promise<void> {
    // A refusal was said in the dialog (a 412, decided meanwhile): the page shows what is stored now. After a success the
    // confirmation has already read it.
    if (!(await this.decisions.reject(a, () => this.reload()))) await this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const adjustment = await firstValueFrom(this.api.getStockAdjustment({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', adjustment });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
