import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import type { PayslipsResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import { ButtonComponent, ErrorStateComponent, PageHeaderComponent, SpinnerComponent, formatDate, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { sideOf } from './runs-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; slips: PayslipsResponse };

/**
 * "Boletas de pago" (UC-PRL-028; slice 20e): one pay slip per employee of a paid lot (`?lote=`) or of a run closed before the lots, to print and sign, with its
 * earnings, deductions, net and payment method (the number of the cheque once paid); `?empleado=` limits it to one labour file. Only
 * whoever may read payroll opens it; the employer's contributions and provisions are not shown to the employee.
 */
@Component({
  selector: 'bba-payroll-payslips-page',
  imports: [PageHeaderComponent, ButtonComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.runs.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (slips(); as s) {
          <bba-page-header [title]="'payroll.payslips.title' | translate: { number: s.number }" [back]="backTarget()">
            <div actions class="no-print">
              <bba-button
                variant="filled"
                icon="print"
                data-testid="print-payslips"
                [label]="'payroll.payslips.print' | translate"
                (clicked)="print()"
              />
            </div>
          </bba-page-header>
          @for (slip of s.payslips; track slip.fileId) {
            <article class="slip" data-testid="payslip" [attr.data-code]="slip.employeeCode">
              <h2 class="heading">
                <span class="mono">{{ slip.employeeCode }}</span> {{ slip.name }}
              </h2>
              <p class="text-secondary">
                {{ slip.position }} · {{ period(s) }}
                @if (s.paymentDate) {
                  · {{ 'payroll.payslips.paidOn' | translate: { date: date(s.paymentDate) } }}
                }
              </p>
              <p class="text-secondary" data-testid="payslip-method" [attr.data-method]="slip.paymentMethod">
                {{ 'payroll.payslips.method' | translate: { method: ('payroll.paymentMethods.' + slip.paymentMethod | translate) } }}
                @if (slip.chequeNumber) {
                  · {{ 'payroll.payslips.cheque' | translate: { number: slip.chequeNumber } }}
                }
              </p>
              <table class="lines">
                <tbody>
                  @for (line of lines(slip.lines); track $index) {
                    <tr data-testid="payslip-line">
                      <td>{{ 'payroll.runs.concept.' + line.concept | translate }}</td>
                      <td class="num">{{ money(line.amount) }}</td>
                      <td class="text-secondary">{{ 'payroll.runs.side.' + side(line.concept) | translate }}</td>
                    </tr>
                  }
                </tbody>
                <tfoot>
                  <tr>
                    <th scope="row">{{ 'payroll.runs.columns.gross' | translate }}</th>
                    <td class="num">{{ money(slip.gross) }}</td>
                    <td></td>
                  </tr>
                  <tr>
                    <th scope="row">{{ 'payroll.runs.columns.deductions' | translate }}</th>
                    <td class="num">{{ money(slip.deductions) }}</td>
                    <td></td>
                  </tr>
                  <tr>
                    <th scope="row">{{ 'payroll.runs.columns.net' | translate }}</th>
                    <td class="num total" data-testid="payslip-net">{{ money(slip.net) }}</td>
                    <td></td>
                  </tr>
                </tfoot>
              </table>
              <p class="signature">{{ 'payroll.payslips.signature' | translate }}</p>
            </article>
          }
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
    .slip {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      break-inside: avoid;
      page-break-after: always;
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .lines {
      width: 100%;
      border-collapse: collapse;
    }
    .lines td,
    .lines th {
      padding: var(--space-1) var(--space-2);
      text-align: start;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: var(--font-weight-semibold);
    }
    .signature {
      margin: var(--space-6) 0 0;
      padding-top: var(--space-1);
      border-top: 1px solid var(--border);
      max-width: 20rem;
    }
    @media print {
      .no-print {
        display: none;
      }
    }
  `
})
export class PayslipsPage {
  readonly id = input.required<string>();
  /** The labour file to print alone (`?empleado=`). */
  readonly empleado = input<string | undefined>();
  /** The paid lot whose slips are printed (`?lote=`, RUN-1). */
  readonly lote = input<string | undefined>();

  private readonly api = inject(PrlApi);
  private readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);
  /** "Volver a …": the run the slips were opened from, else the run (UX-2). */
  protected readonly backTarget = computed(() =>
    this.origin.back({ url: `/nomina/planillas/${this.id()}`, label: this.translate.instant('payroll.payslips.back') as string })
  );
  private readonly document = inject(DOCUMENT);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly slips = () => {
    const load = this.load();
    return load.state === 'ready' ? load.slips : null;
  };

  constructor() {
    effect(() => {
      this.id();
      this.empleado();
      this.lote();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const employeeId = this.empleado();
      const lotId = this.lote();
      const slips = await firstValueFrom(
        this.api.getPayrollPayslips({
          path: { id: this.id() },
          query: { ...(employeeId ? { employeeId } : {}), ...(lotId ? { lotId } : {}) }
        })
      );
      this.load.set({ state: 'ready', slips });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The lines of the employee's side: earnings and deductions, not the employer's contributions or provisions. */
  protected lines<T extends { concept: string }>(lines: T[]): T[] {
    return lines.filter((line) => ['earning', 'deduction'].includes(sideOf(line.concept)));
  }

  protected side(concept: string): string {
    return sideOf(concept);
  }

  protected period(slips: PayslipsResponse): string {
    return `${formatDate(slips.periodStart)} - ${formatDate(slips.periodEnd)}`;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected print(): void {
    this.document.defaultView?.print();
  }
}
