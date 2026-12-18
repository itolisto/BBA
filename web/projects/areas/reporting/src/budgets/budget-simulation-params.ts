import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatAmount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { merge } from 'rxjs';
import { Lookups } from './budget-lookups';
import {
  ADJUSTMENT_KINDS,
  ALL_MONTHS,
  type CellRef,
  EXCEPTION_KINDS,
  type ExceptionKind,
  type ExceptionParameter,
  type GroupParameter,
  MAX_AMOUNT,
  MAX_EXCEPTIONS,
  MAX_GROUPS,
  NEUTRAL,
  type OverrideParameter,
  type SimParameters,
  type Spread,
  bpToPercent,
  keyOf,
  monthsOf,
  percentToBp,
  unitsToThousandths,
  wholeYear
} from './budget-simulation-rules';

/** What the form holds now: the parameters, and the one thing that keeps them from being sent, if any (a key of `reporting.simulation.problem`). */
export interface ParametersState {
  readonly parameters: SimParameters;
  readonly problem: string | null;
}

const MONTH_VALUES = ALL_MONTHS.map(String);

/**
 * The parameters of a simulation (UC-REP-045): the general adjustment (a percentage or a fixed amount over chosen months), the way
 * the base is spread, group rates, an account's exceptions and the final amounts per cell and month. A percentage is typed as
 * percent and sent as basis points; amounts are money in cents. It only gathers what was typed: the server validates every limit
 * (REP_BUDGET_SIMULATION_INVALID, said by the page).
 */
@Component({
  selector: 'bba-simulation-params',
  imports: [
    ButtonComponent,
    CardComponent,
    ComboboxComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    ButtonToggleGroupComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="params">
      <bba-card [heading]="'reporting.simulation.adjustment.heading' | translate">
        <div class="row" data-testid="adjustment">
          <bba-select
            class="field-kind"
            data-testid="adjustment-kind"
            [label]="'reporting.simulation.adjustment.kind' | translate"
            [control]="adjKind"
            [options]="adjustmentKinds"
          />
          @if (adjKind.value === 'FIXED') {
            <bba-money-input
              class="field-value"
              data-testid="adjustment-fixed"
              [label]="'reporting.simulation.adjustment.fixed' | translate"
              [allowNegative]="true"
              [control]="adjFixed"
              [hint]="'reporting.simulation.adjustment.fixedHint' | translate"
            />
          } @else {
            <bba-field
              class="field-value"
              data-testid="adjustment-percent"
              inputMode="decimal"
              [label]="'reporting.simulation.adjustment.percent' | translate"
              [control]="adjPercent"
              [hint]="'reporting.simulation.adjustment.percentHint' | translate"
            />
          }
          <bba-select
            class="field-kind"
            data-testid="spread"
            [label]="'reporting.simulation.spread.label' | translate"
            [control]="spread"
            [options]="spreadOptions"
          />
        </div>
        <p class="legend">{{ 'reporting.simulation.adjustment.months' | translate }}</p>
        <bba-button-toggle-group
          data-testid="adjustment-months"
          [label]="'reporting.simulation.adjustment.months' | translate"
          [options]="monthToggles()"
          [(selected)]="adjMonths"
        />
        @if (problem(); as key) {
          <p class="problem" role="alert" data-testid="params-problem">{{ 'reporting.simulation.problem.' + key | translate }}</p>
        }
      </bba-card>

      <bba-card [heading]="'reporting.simulation.groups.heading' | translate: { max: maxGroups }">
        <p class="legend">{{ 'reporting.simulation.groups.hint' | translate }}</p>
        <div class="row">
          <bba-combobox
            class="field-cell"
            data-testid="group-cell"
            [label]="'reporting.simulation.cell' | translate"
            [control]="groupCell"
            [options]="cellOptions()"
          />
          <bba-button
            variant="outlined"
            icon="add"
            data-testid="group-add-cell"
            [label]="'reporting.simulation.groups.addCell' | translate"
            [disabled]="!groupCell.value"
            (clicked)="addGroupCell()"
          />
        </div>
        @if (groupCells().length > 0) {
          <ul class="chips" data-testid="group-pending">
            @for (key of groupCells(); track key) {
              <li>
                {{ cellText(key) }}
                <bba-button
                  variant="text"
                  size="sm"
                  [label]="'reporting.simulation.remove' | translate"
                  [ariaLabel]="'reporting.simulation.removeCell' | translate: { cell: cellText(key) }"
                  (clicked)="removeGroupCell(key)"
                />
              </li>
            }
          </ul>
        }
        <div class="row">
          <bba-field
            class="field-value"
            data-testid="group-rate"
            inputMode="decimal"
            [label]="'reporting.simulation.groups.rate' | translate"
            [control]="groupRate"
            [hint]="'reporting.simulation.adjustment.percentHint' | translate"
          />
          <bba-button
            variant="outlined"
            icon="add"
            data-testid="group-add"
            [label]="'reporting.simulation.groups.add' | translate"
            [disabled]="!groupReady() || groups().length >= maxGroups"
            (clicked)="addGroup()"
          />
        </div>
        @if (groups().length > 0) {
          <ul class="list" data-testid="groups">
            @for (group of groups(); track $index) {
              <li data-testid="group">
                {{ 'reporting.simulation.groups.item' | translate: { count: group.cells.length, rate: percent(group.rate) } }}
                <bba-button
                  variant="text"
                  size="sm"
                  [label]="'reporting.simulation.remove' | translate"
                  [ariaLabel]="'reporting.simulation.removeGroup' | translate: { number: $index + 1 }"
                  (clicked)="removeGroup($index)"
                />
              </li>
            }
          </ul>
        }
      </bba-card>

      <bba-card [heading]="'reporting.simulation.exceptions.heading' | translate">
        <p class="legend">{{ 'reporting.simulation.exceptions.hint' | translate }}</p>
        <div class="row">
          <bba-combobox
            class="field-cell"
            data-testid="exception-account"
            [label]="'reporting.simulation.exceptions.account' | translate"
            [control]="excAccount"
            [options]="accountOptions()"
          />
          <bba-select
            class="field-kind"
            data-testid="exception-kind"
            [label]="'reporting.simulation.exceptions.kind' | translate"
            [control]="excKind"
            [options]="exceptionKinds"
          />
          @switch (excKind.value) {
            @case ('FIXED') {
              <bba-money-input
                class="field-value"
                data-testid="exception-fixed"
                [label]="'reporting.simulation.adjustment.fixed' | translate"
                [allowNegative]="true"
                [control]="excFixed"
              />
            }
            @case ('PRICE') {
              <bba-money-input
                class="field-value"
                data-testid="exception-price"
                [label]="'reporting.simulation.exceptions.price' | translate"
                [control]="excPrice"
              />
              <bba-field
                class="field-value"
                data-testid="exception-units"
                inputMode="decimal"
                [label]="'reporting.simulation.exceptions.units' | translate"
                [control]="excUnits"
              />
            }
            @default {
              <bba-field
                class="field-value"
                data-testid="exception-percent"
                inputMode="decimal"
                [label]="'reporting.simulation.adjustment.percent' | translate"
                [control]="excPercent"
              />
            }
          }
        </div>
        <bba-button-toggle-group
          data-testid="exception-months"
          [label]="'reporting.simulation.exceptions.months' | translate"
          [options]="monthToggles()"
          [(selected)]="excMonths"
        />
        <div class="row">
          <bba-button
            variant="outlined"
            icon="add"
            data-testid="exception-add"
            [label]="'reporting.simulation.exceptions.add' | translate"
            [disabled]="!exceptionReady() || exceptions().length >= maxExceptions"
            (clicked)="addException()"
          />
        </div>
        @if (exceptions().length > 0) {
          <ul class="list" data-testid="exceptions">
            @for (exception of exceptions(); track $index) {
              <li data-testid="exception">
                {{ exceptionText(exception) }}
                <bba-button
                  variant="text"
                  size="sm"
                  [label]="'reporting.simulation.remove' | translate"
                  [ariaLabel]="'reporting.simulation.removeException' | translate: { number: $index + 1 }"
                  (clicked)="removeException($index)"
                />
              </li>
            }
          </ul>
        }
      </bba-card>

      <bba-card [heading]="'reporting.simulation.overrides.heading' | translate">
        <p class="legend">{{ 'reporting.simulation.overrides.hint' | translate }}</p>
        <div class="row">
          <bba-combobox
            class="field-cell"
            data-testid="override-cell"
            [label]="'reporting.simulation.cell' | translate"
            [control]="ovCell"
            [options]="cellOptions()"
          />
          <bba-select
            class="field-kind"
            data-testid="override-month"
            [label]="'reporting.simulation.month' | translate"
            [control]="ovMonth"
            [options]="monthOptions"
          />
          <bba-money-input
            class="field-value"
            data-testid="override-amount"
            [label]="'reporting.simulation.overrides.amount' | translate"
            [allowNegative]="true"
            [control]="ovAmount"
          />
          <bba-button
            variant="outlined"
            icon="add"
            data-testid="override-add"
            [label]="'reporting.simulation.overrides.add' | translate"
            [disabled]="!overrideReady()"
            (clicked)="addOverride()"
          />
        </div>
        @if (overrides().length > 0) {
          <ul class="list" data-testid="overrides">
            @for (override of overrides(); track $index) {
              <li data-testid="override">
                {{ overrideText(override) }}
                <bba-button
                  variant="text"
                  size="sm"
                  [label]="'reporting.simulation.remove' | translate"
                  [ariaLabel]="'reporting.simulation.removeOverride' | translate: { number: $index + 1 }"
                  (clicked)="removeOverride($index)"
                />
              </li>
            }
          </ul>
        }
      </bba-card>
    </div>
  `,
  styles: `
    .params {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(30rem, 100%), 1fr));
      gap: var(--space-4);
      align-items: start;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
      margin-bottom: var(--space-3);
    }
    .field-kind {
      flex: 1 1 11rem;
    }
    .field-value {
      flex: 1 1 11rem;
    }
    .field-cell {
      flex: 2 1 16rem;
    }
    .legend {
      margin: 0 0 var(--space-2);
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .problem {
      margin: var(--space-3) 0 0;
      color: var(--danger);
      font-size: var(--font-size-caption);
    }
    .chips,
    .list {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      margin: 0 0 var(--space-3);
      padding: 0;
      list-style: none;
    }
    .chips li,
    .list li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
      overflow-wrap: anywhere;
    }
  `
})
export class SimulationParamsComponent {
  /** The cells of the base, as the groups and the final amounts may name them. */
  readonly cells = input.required<readonly CellRef[]>();
  readonly lookups = input<Lookups>(Lookups.EMPTY);
  /** "Sin asignar", in the person's words. */
  readonly unassigned = input.required<string>();
  /** The parameters as typed now and what keeps them from being sent. */
  readonly changed = output<ParametersState>();

  private readonly translate = inject(TranslateService);

  protected readonly maxGroups = MAX_GROUPS;
  protected readonly maxExceptions = MAX_EXCEPTIONS;

  protected readonly adjustmentKinds: SelectOption[] = ADJUSTMENT_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`reporting.simulation.adjustment.kinds.${value}`) as string
  }));
  protected readonly exceptionKinds: SelectOption[] = EXCEPTION_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`reporting.simulation.exceptions.kinds.${value}`) as string
  }));
  protected readonly spreadOptions: SelectOption[] = (['MONTHLY', 'EVEN'] as const).map((value) => ({
    value,
    label: this.translate.instant(`reporting.simulation.spread.${value}`) as string
  }));
  protected readonly monthOptions: SelectOption[] = ALL_MONTHS.map((month) => ({
    value: String(month),
    label: this.translate.instant(`reporting.month.${month}`) as string
  }));
  protected readonly monthToggles = computed(() =>
    ALL_MONTHS.map((month) => ({ value: String(month), label: this.translate.instant(`reporting.monthShort.${month}`) as string }))
  );

  protected readonly adjKind = new FormControl<string | null>('PERCENT');
  protected readonly adjPercent = new FormControl('0', { nonNullable: true });
  protected readonly adjFixed = new FormControl<number | null>(null);
  protected readonly adjMonths = signal<readonly string[]>(MONTH_VALUES);
  protected readonly spread = new FormControl<string | null>('MONTHLY');

  protected readonly groupCell = new FormControl<string | null>(null);
  protected readonly groupRate = new FormControl('', { nonNullable: true });
  protected readonly groupCells = signal<readonly string[]>([]);
  protected readonly groups = signal<readonly GroupParameter[]>([]);

  protected readonly excAccount = new FormControl<string | null>(null);
  protected readonly excKind = new FormControl<string | null>('PERCENT');
  protected readonly excPercent = new FormControl('', { nonNullable: true });
  protected readonly excFixed = new FormControl<number | null>(null);
  protected readonly excPrice = new FormControl<number | null>(null);
  protected readonly excUnits = new FormControl('', { nonNullable: true });
  protected readonly excMonths = signal<readonly string[]>(MONTH_VALUES);
  protected readonly exceptions = signal<readonly ExceptionParameter[]>([]);

  protected readonly ovCell = new FormControl<string | null>(null);
  protected readonly ovMonth = new FormControl<string | null>('1');
  protected readonly ovAmount = new FormControl<number | null>(null);
  protected readonly overrides = signal<readonly OverrideParameter[]>([]);

  /** Bumped on every change of a control, so the computed state follows the forms. */
  private readonly edits = signal(0);

  private readonly byKey = computed(() => new Map(this.cells().map((cell) => [keyOf(cell), cell])));
  protected readonly cellOptions = computed<ComboOption[]>(() =>
    this.cells().map((cell) => ({ value: keyOf(cell), label: this.describe(cell) }))
  );
  protected readonly accountOptions = computed<ComboOption[]>(() => {
    const seen = new Set<string>();
    const options: ComboOption[] = [];
    for (const cell of this.cells()) {
      if (seen.has(cell.accountId)) continue;
      seen.add(cell.accountId);
      options.push({ value: cell.accountId, label: this.lookups().account(cell.accountId) });
    }
    return options;
  });

  private readonly adjustmentMonths = computed(() => monthsOf(this.adjMonths()));

  /** The general adjustment as typed; null while its value does not read. */
  private readonly adjustment = computed(() => {
    this.edits();
    const months = this.adjustmentMonths();
    if (this.adjKind.value === 'FIXED') return { kind: 'FIXED' as const, value: this.adjFixed.value ?? 0, months };
    const text = this.adjPercent.value.trim();
    const bp = text === '' ? 0 : percentToBp(text);
    return bp === null ? null : { kind: 'PERCENT' as const, value: bp, months };
  });

  protected readonly problem = computed<string | null>(() => {
    const adjustment = this.adjustment();
    if (adjustment === null) return 'ADJUSTMENT';
    if (adjustment.months.length === 0) return 'MONTHS';
    if (this.spread.value === 'EVEN' && !wholeYear(adjustment.months)) return 'EVEN_MONTHS';
    return null;
  });

  protected readonly state = computed<ParametersState>(() => ({
    parameters: {
      adjustment: this.adjustment() ?? NEUTRAL.adjustment,
      spread: (this.spread.value ?? 'MONTHLY') as Spread,
      groups: this.groups(),
      exceptions: this.exceptions(),
      overrides: this.overrides()
    },
    problem: this.problem()
  }));

  constructor() {
    merge(
      this.adjKind.valueChanges,
      this.adjPercent.valueChanges,
      this.adjFixed.valueChanges,
      this.spread.valueChanges,
      this.groupCell.valueChanges,
      this.groupRate.valueChanges,
      this.excAccount.valueChanges,
      this.excKind.valueChanges,
      this.excPercent.valueChanges,
      this.excFixed.valueChanges,
      this.excPrice.valueChanges,
      this.excUnits.valueChanges,
      this.ovCell.valueChanges,
      this.ovMonth.valueChanges,
      this.ovAmount.valueChanges
    )
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.edits.update((n) => n + 1));
    effect(() => {
      const state = this.state();
      untracked(() => this.changed.emit(state));
    });
    // The base changed: what named its old cells is gone.
    effect(() => {
      this.cells();
      untracked(() => {
        this.groupCells.set([]);
        this.groups.set([]);
        this.exceptions.set([]);
        this.overrides.set([]);
        this.groupCell.setValue(null);
        this.excAccount.setValue(null);
        this.ovCell.setValue(null);
      });
    });
  }

  private describe(cell: CellRef): string {
    return this.lookups().cell(cell.accountId, cell.costCenterId, cell.businessLineId, this.unassigned());
  }

  protected cellText(key: string): string {
    const cell = this.byKey().get(key);
    return cell ? this.describe(cell) : key;
  }

  protected percent(bp: number): string {
    return bpToPercent(bp);
  }

  // Groups.
  protected groupReady(): boolean {
    this.edits();
    return this.groupCells().length > 0 && percentToBp(this.groupRate.value) !== null;
  }

  protected addGroupCell(): void {
    const key = this.groupCell.value;
    if (!key || this.groupCells().includes(key)) return;
    this.groupCells.update((keys) => [...keys, key]);
    this.groupCell.setValue(null);
  }

  protected removeGroupCell(key: string): void {
    this.groupCells.update((keys) => keys.filter((item) => item !== key));
  }

  protected addGroup(): void {
    const rate = percentToBp(this.groupRate.value);
    const cells = this.groupCells()
      .map((key) => this.byKey().get(key))
      .filter((cell): cell is CellRef => !!cell);
    if (rate === null || cells.length === 0) return;
    this.groups.update((groups) => [...groups, { cells, rate }]);
    this.groupCells.set([]);
    this.groupRate.setValue('');
  }

  protected removeGroup(index: number): void {
    this.groups.update((groups) => groups.filter((_, position) => position !== index));
  }

  // Exceptions.
  protected exceptionReady(): boolean {
    this.edits();
    if (!this.excAccount.value || monthsOf(this.excMonths()).length === 0) return false;
    switch (this.excKind.value) {
      case 'FIXED':
        return this.excFixed.value !== null;
      case 'PRICE':
        return this.excPrice.value !== null && unitsToThousandths(this.excUnits.value) !== null;
      default:
        return percentToBp(this.excPercent.value) !== null;
    }
  }

  protected addException(): void {
    const accountId = this.excAccount.value;
    if (!accountId || !this.exceptionReady()) return;
    const kind = (this.excKind.value ?? 'PERCENT') as ExceptionKind;
    const exception: ExceptionParameter = {
      accountId,
      cells: null,
      kind,
      value: kind === 'FIXED' ? this.excFixed.value : kind === 'PERCENT' ? percentToBp(this.excPercent.value) : null,
      price: kind === 'PRICE' ? this.excPrice.value : null,
      units: kind === 'PRICE' ? unitsToThousandths(this.excUnits.value) : null,
      months: monthsOf(this.excMonths())
    };
    this.exceptions.update((list) => [...list, exception]);
    this.excAccount.setValue(null);
    this.excPercent.setValue('');
    this.excFixed.setValue(null);
    this.excPrice.setValue(null);
    this.excUnits.setValue('');
  }

  protected removeException(index: number): void {
    this.exceptions.update((list) => list.filter((_, position) => position !== index));
  }

  protected exceptionText(exception: ExceptionParameter): string {
    const amount =
      exception.kind === 'PERCENT'
        ? `${bpToPercent(exception.value ?? 0)} %`
        : exception.kind === 'FIXED'
          ? formatAmount(exception.value ?? 0)
          : `${formatAmount(exception.price ?? 0)} × ${(exception.units ?? 0) / 1000}`;
    const months = wholeYear(exception.months)
      ? (this.translate.instant('reporting.simulation.allMonths') as string)
      : exception.months.map((month) => this.translate.instant(`reporting.monthShort.${month}`) as string).join(', ');
    return this.translate.instant('reporting.simulation.exceptions.item', {
      account: this.lookups().account(exception.accountId),
      kind: this.translate.instant(`reporting.simulation.exceptions.kinds.${exception.kind}`),
      amount,
      months
    }) as string;
  }

  // Final amounts.
  protected overrideReady(): boolean {
    this.edits();
    return !!this.ovCell.value && !!this.ovMonth.value && this.ovAmount.value !== null && Math.abs(this.ovAmount.value) <= MAX_AMOUNT;
  }

  protected addOverride(): void {
    const cell = this.byKey().get(this.ovCell.value ?? '');
    const month = Number(this.ovMonth.value);
    const amount = this.ovAmount.value;
    if (!cell || !this.overrideReady() || amount === null) return;
    this.overrides.update((list) => [...list, { cell, month, amount }]);
    this.ovCell.setValue(null);
    this.ovAmount.setValue(null);
  }

  protected removeOverride(index: number): void {
    this.overrides.update((list) => list.filter((_, position) => position !== index));
  }

  protected overrideText(override: OverrideParameter): string {
    return this.translate.instant('reporting.simulation.overrides.item', {
      cell: this.describe(override.cell),
      month: this.translate.instant(`reporting.month.${override.month}`),
      amount: formatAmount(override.amount)
    }) as string;
  }
}
