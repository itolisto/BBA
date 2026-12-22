import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayrollLotResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  CardComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { monthTitle } from '../payroll-rules';
import { LOT_STATUS_TONE, type LotStatus } from '../runs/runs-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; lot: PayrollLotResponse };

/**
 * A payment lot (UC-PRL-074; RUN-1, BR-PRL-051): its number, status, bank and amount, its payment (date, transfer reference, the NOM and
 * PROV entries) and the people it pays, each with the payment method and the bank details taken when the run was sent, the account
 * masked. A line of a released case says so. Read-only; the run's page pays and voids.
 */
@Component({
  selector: 'bba-payroll-lot-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    CardComponent,
    KeyValueComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.lots.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'payroll.lots.title' | translate" [back]="backTarget" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (lot(); as l) {
          <bba-page-header [title]="l.number" [subtitle]="subtitle(l)" [back]="backTarget">
            <div meta>
              <bba-status-tag data-testid="lot-status" [tone]="tone(l.status)" [label]="'payroll.lots.status.' + l.status | translate" />
            </div>
          </bba-page-header>

          <div class="sections">
            <bba-card [heading]="'payroll.lots.summary' | translate">
              <bba-key-value data-testid="lot-summary" [items]="summary()" />
              <p class="text-secondary">
                <a class="link" data-testid="lot-run-link" [routerLink]="['/nomina/planillas', l.runId]" [state]="origin.from()">{{
                  'payroll.lots.openRun' | translate: { number: l.runNumber }
                }}</a>
              </p>
            </bba-card>
            <bba-card [heading]="'payroll.lots.payment' | translate">
              @if (l.payment) {
                <bba-key-value data-testid="lot-payment" [items]="payment()" />
                <!-- PAY-05: each entry's number opens the entry (KeyValueItem has no link yet). -->
                <dl class="entries">
                  @if (l.payment.entryNumber && l.payment.entryId) {
                    <div class="entry">
                      <dt class="text-secondary">{{ 'payroll.lots.entryNom' | translate }}</dt>
                      <dd>
                        <a
                          class="link mono"
                          data-testid="lot-entry-link"
                          [routerLink]="['/contabilidad/partidas', l.payment.entryId]"
                          [state]="origin.from()"
                          >{{ l.payment.entryNumber }}</a
                        >
                      </dd>
                    </div>
                  }
                  @if (l.payment.provisionEntryNumber && l.payment.provisionEntryId) {
                    <div class="entry">
                      <dt class="text-secondary">{{ 'payroll.lots.entryProvision' | translate }}</dt>
                      <dd>
                        <a
                          class="link mono"
                          data-testid="lot-provision-link"
                          [routerLink]="['/contabilidad/partidas', l.payment.provisionEntryId]"
                          [state]="origin.from()"
                          >{{ l.payment.provisionEntryNumber }}</a
                        >
                      </dd>
                    </div>
                  }
                </dl>
              } @else {
                <p class="text-secondary" data-testid="lot-unpaid">{{ 'payroll.lots.unpaid' | translate }}</p>
              }
            </bba-card>
          </div>

          <section class="section">
            <h2 class="heading">{{ 'payroll.lots.lines' | translate }}</h2>
            <bba-table data-testid="lot-lines" [label]="'payroll.lots.lines' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col">{{ 'payroll.runs.columns.method' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.lots.columns.bank' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.lots.columns.account' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of l.lines; track line.employeeId) {
                  <tr data-testid="lot-line" [attr.data-code]="line.employeeCode" [attr.data-source]="line.source">
                    <th scope="row">
                      <span class="mono code">{{ line.employeeCode }}</span>
                      <span class="text-secondary name">{{ line.name }}</span>
                      @if (line.heldCaseId) {
                        <span class="text-secondary" data-testid="lot-line-case">{{ 'payroll.lots.fromCase' | translate }}</span>
                      }
                    </th>
                    <td data-testid="lot-line-method" [attr.data-method]="line.method">
                      {{ 'payroll.paymentMethods.' + line.method | translate }}
                    </td>
                    <td class="hide-sm">{{ line.bankName ?? '—' }}</td>
                    <td class="hide-sm mono" data-testid="lot-line-account">
                      {{ line.accountNumberMasked ?? '—' }}
                      @if (line.accountType) {
                        <span class="text-secondary"> {{ 'payroll.lots.accountType.' + line.accountType | translate }}</span>
                      }
                    </td>
                    <td class="num">{{ money(line.net) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </section>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .entries {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: var(--space-3) 0 0;
    }
    .entry {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1) var(--space-3);
    }
    .entry dt,
    .entry dd {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(20rem, 1fr));
      gap: var(--space-4);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollLotPage {
  readonly id = input.required<string>();

  private readonly api = inject(PrlApi);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);

  /** "Volver a …": the page the lot was opened from, else the list of lots (UX-2). */
  protected readonly backTarget = this.origin.back({ url: '/nomina/lotes', label: this.translate.instant('payroll.lots.back') as string });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly lot = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.lot : null;
  });

  protected readonly summary = computed<KeyValueItem[]>(() => {
    const l = this.lot();
    if (!l) return [];
    return [
      { label: this.t('run'), value: l.runNumber, mono: true },
      { label: this.t('kind'), value: this.translate.instant(`payroll.runs.kind.${l.runKind}`) },
      { label: this.t('bank'), value: l.bankAccountName ?? '—' },
      { label: this.t('amount'), value: formatMoney(l.amount) },
      { label: this.t('employees'), value: String(l.lines.length) }
    ];
  });

  protected readonly payment = computed<KeyValueItem[]>(() => {
    const payment = this.lot()?.payment;
    if (!payment) return [];
    return [
      { label: this.t('paymentDate'), value: formatDate(payment.paymentDate) },
      { label: this.t('reference'), value: payment.transferReference ?? '—', mono: true },
      // The entries' numbers are links, below (PAY-05); without an id (or a number) they read "—" here.
      ...(payment.entryId && payment.entryNumber ? [] : [{ label: this.t('entryNom'), value: payment.entryNumber ?? '—', mono: true }]),
      ...(payment.provisionEntryId && payment.provisionEntryNumber
        ? []
        : [{ label: this.t('entryProvision'), value: payment.provisionEntryNumber ?? '—', mono: true }])
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', lot: await firstValueFrom(this.api.getPayrollLot({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected tone(status: string) {
    return LOT_STATUS_TONE[status as LotStatus];
  }

  protected subtitle(lot: PayrollLotResponse): string {
    // The month, the cut and the sequence come from the lot's own fields: its number (LOT-YYYY-NNNNNN) carries none of them.
    const period = `${this.translate.instant('payroll.lots.ofRun', { number: lot.runNumber })} · ${monthTitle(this.translate, lot.periodMonth)} · ${this.translate.instant(`payroll.lots.period.${lot.periodKind}`)}`;
    return lot.sequence > 0 ? `${period} · ${this.translate.instant('payroll.lots.complement', { n: lot.sequence })}` : period;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  private t(key: string): string {
    return this.translate.instant(`payroll.lots.${key}`);
  }
}
