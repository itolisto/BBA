import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { BudgetYearResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  FieldComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatInstant,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BudgetLineManagers } from './budget-line-managers';
import { workableYear, yearChoices, yearOf } from './budget-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: BudgetYearResponse };

/**
 * "Control presupuestario" (UC-REP-029, UC-REP-030; V270 R-24, N-27): a fiscal year's warning threshold, the percentage of use from
 * which a budget cell is in "Alerta" (BR-REP-029), with its history, newest first. The year is in the URL (`?anio=`). Whoever holds
 * `budget.configure` changes it (a new row of the history, never an edit); the others read it. The year is the current one -3 to +5
 * (BR-REP-015): another year shows its threshold and no form.
 */
@Component({
  selector: 'bba-budget-control-page',
  imports: [
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    CardComponent,
    FieldComponent,
    ButtonComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BudgetLineManagers,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.budgetControl.title' | translate" [subtitle]="'reporting.budgetControl.subtitle' | translate" />

    <bba-filters-bar [active]="false">
      <bba-select
        class="year"
        data-testid="year"
        [label]="'reporting.budgets.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.budgetControl.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <bba-card [heading]="'reporting.budgetControl.threshold' | translate">
            <p data-testid="threshold">
              {{ 'reporting.budgetControl.inForce' | translate: { year: a.year, percent: a.threshold.percent } }}
              @if (a.threshold.default) {
                <bba-status-tag tone="neutral" [label]="'reporting.budgetControl.default' | translate" data-testid="threshold-default" />
              }
            </p>
            <p class="text-secondary">{{ 'reporting.budgetControl.meaning' | translate: { percent: a.threshold.percent } }}</p>
            @if (canConfigure && workable()) {
              <form class="set no-print" (submit)="$event.preventDefault(); save()">
                <bba-field
                  class="percent"
                  data-testid="threshold-input"
                  inputMode="numeric"
                  [label]="'reporting.budgetControl.percent' | translate"
                  [hint]="'reporting.budgetControl.percentHint' | translate"
                  [control]="percent"
                />
                <bba-button
                  type="submit"
                  variant="filled"
                  data-testid="threshold-save"
                  [label]="'reporting.budgetControl.save' | translate"
                  [loading]="saving()"
                  [disabled]="percent.invalid"
                />
              </form>
              @if (failure(); as failed) {
                <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
              }
            }
          </bba-card>

          <bba-card [heading]="'reporting.budgetControl.history' | translate">
            @if (a.history.length === 0) {
              <p class="text-secondary" data-testid="no-history">{{ 'reporting.budgetControl.noHistory' | translate }}</p>
            } @else {
              <bba-table [stickyFirstColumn]="true" data-testid="threshold-history" [label]="'reporting.budgetControl.history' | translate">
                <thead>
                  <tr>
                    <th scope="col" class="num">{{ 'reporting.budgetControl.percent' | translate }}</th>
                    <th scope="col">{{ 'reporting.budgetControl.setBy' | translate }}</th>
                    <th scope="col">{{ 'reporting.budgetControl.setAt' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (change of a.history; track change.setAt) {
                    <tr data-testid="threshold-change">
                      <td class="num">{{ change.percent }} %</td>
                      <td>{{ change.setBy.name ?? '—' }}</td>
                      <td class="cell-nowrap">{{ instant(change.setAt) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>
        }
      }
    }

    <!-- UC-REP-031, UC-REP-047 (V270 T-BUD B2): who prepares the segments of each business line; not per year. -->
    <bba-budget-line-managers data-testid="line-managers-card" />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .year {
      flex: 0 0 9rem;
    }
    .set {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .percent {
      flex: 0 0 12rem;
    }
  `
})
export class BudgetControlPage implements OnInit {
  readonly anio = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly canConfigure = this.session.can('budget.configure');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private generation = 0;

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly percent = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.pattern(/^\d{1,3}$/), Validators.min(1), Validators.max(100)]
  });

  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  protected readonly workable = computed(() => {
    const answer = this.answer();
    return answer !== null && workableYear(answer.year, this.today);
  });

  constructor() {
    effect(() => {
      this.anio();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.yearControl.setValue(this.anio() && /^\d{4}$/.test(this.anio()!) ? this.anio()! : String(yearOf(undefined, this.today)), {
      emitEvent: false
    });
    this.yearControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((year) => void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' }));
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getBudgetYear({ path: { year: yearOf(this.anio(), this.today) } }));
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', answer });
      this.percent.setValue(String(answer.threshold.percent));
      this.failure.set(null);
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-REP-030: "Guardar umbral". A percentage already in force writes nothing; the page shows what is stored now. */
  protected async save(): Promise<void> {
    const answer = this.answer();
    if (!answer || this.saving() || this.percent.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.setBudgetThreshold({ path: { year: answer.year } }, { percent: Number(this.percent.value) })
      );
      this.load.set({ state: 'ready', answer: saved });
      this.toast.success('reporting.budgetControl.saved', { year: saved.year, percent: saved.threshold.percent });
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } });
    } finally {
      this.saving.set(false);
    }
  }
}
