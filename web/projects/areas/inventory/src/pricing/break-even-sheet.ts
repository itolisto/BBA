import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ButtonComponent, KeyValueComponent, type KeyValueItem, MoneyInputComponent, formatCount, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type BreakEven, breakEven } from './pricing-rules';

/**
 * "Cédula de fijación" of "Fijación de precios" (the break-even sheet, N-3d; T-PRICE stage 3, `stock_cost.read`): web only, no
 * endpoint and nothing saved (user's answer 2, 2026-12-08). From the period's fixed costs, the variable cost per unit and a price
 * with IVA, the contribution per unit and the units that cover the fixed costs; printed from the print layout. No Excel.
 */
@Component({
  selector: 'bba-break-even-sheet',
  imports: [ReactiveFormsModule, ButtonComponent, KeyValueComponent, MoneyInputComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="text-secondary note no-print">{{ 'inventory.pricing.breakEven.note' | translate }}</p>
    <p class="print-only cut">{{ 'inventory.pricing.tabs.breakEven' | translate }}</p>
    <div class="inputs">
      <bba-money-input data-testid="be-fixed" [label]="'inventory.pricing.breakEven.fixed' | translate" [control]="fixed" />
      <bba-money-input data-testid="be-variable" [label]="'inventory.pricing.breakEven.variable' | translate" [control]="variable" />
      <bba-money-input data-testid="be-price" [label]="'inventory.pricing.breakEven.price' | translate" [control]="price" />
    </div>
    @if (result(); as r) {
      <bba-key-value data-testid="be-results" [items]="items(r)" />
      @if (r.units === null) {
        <p class="form-error" role="alert" data-testid="be-none">{{ 'inventory.pricing.breakEven.noContribution' | translate }}</p>
      }
      <div class="actions no-print">
        <bba-button
          variant="outlined"
          icon="print"
          data-testid="print"
          [label]="'inventory.pricing.report.print' | translate"
          (clicked)="print()"
        />
      </div>
    } @else {
      <p class="text-secondary note">{{ 'inventory.pricing.breakEven.fill' | translate }}</p>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      max-width: 40rem;
    }
    .note,
    .cut {
      margin: 0;
    }
    .inputs {
      display: grid;
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      justify-content: flex-end;
    }
  `
})
export class BreakEvenSheet {
  /** The IVA rate in force today, basis points (UC-INV-023's answer); null until known. */
  readonly vatRateBp = input<number | null>(null);

  protected readonly fixed = new FormControl<number | null>(null);
  protected readonly variable = new FormControl<number | null>(null);
  protected readonly price = new FormControl<number | null>(null);
  private readonly fixedValue = toSignal(this.fixed.valueChanges, { initialValue: null });
  private readonly variableValue = toSignal(this.variable.valueChanges, { initialValue: null });
  private readonly priceValue = toSignal(this.price.valueChanges, { initialValue: null });

  protected readonly result = computed(() =>
    breakEven(this.fixedValue() ?? null, this.variableValue() ?? null, this.priceValue() ?? null, this.vatRateBp() ?? null)
  );

  private readonly translate = inject(TranslateService);

  protected items(r: BreakEven): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`inventory.pricing.breakEven.${key}`) as string;
    return [
      { label: t('netPrice'), value: this.money(r.netPrice) },
      { label: t('contribution'), value: this.money(r.contribution) },
      { label: t('units'), value: r.units === null ? null : formatCount(r.units) },
      { label: t('sales'), value: this.money(r.sales) }
    ];
  }

  protected money(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }

  protected print(): void {
    window.print();
  }
}
