import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import type { YieldSimulationResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { bpsToPercent, parsePercent } from '../members/member-rules';

/**
 * "Simular rendimiento del año" (UC-ASO-023): how the year's yield on the member's savings would be worked out and shared, from the
 * balance at the end of each day. A disclosure on the member's savings card: the year, and a scenario rate that counts only while the
 * year has no agreement (`ASO_RATE_UNDEFINED` otherwise). The answer shows every intermediate figure and where the rate came from.
 * Nothing is stored or posted.
 */
@Component({
  selector: 'bba-yield-simulation',
  imports: [MatIcon, ReactiveFormsModule, BannerComponent, ButtonComponent, FieldComponent, KeyValueComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="disclosure">
      <button
        type="button"
        class="toggle"
        data-testid="simulate-toggle"
        [attr.aria-expanded]="open()"
        aria-controls="yield-simulation-panel"
        (click)="open.set(!open())"
      >
        <mat-icon aria-hidden="true">{{ open() ? 'expand_more' : 'chevron_right' }}</mat-icon>
        <span>{{ 'association.savings.simulation.title' | translate }}</span>
      </button>
      @if (open()) {
        <div id="yield-simulation-panel" class="panel" data-testid="simulation">
          <p class="text-secondary note">{{ 'association.savings.simulation.note' | translate }}</p>
          <form [formGroup]="form" (ngSubmit)="simulate()" novalidate>
            <div class="row">
              <bba-field
                name="year"
                inputMode="numeric"
                data-testid="simulation-year"
                [label]="'association.savings.simulation.year' | translate"
                [control]="form.controls.year"
                [maxLength]="4"
              />
              <bba-field
                name="scenarioRate"
                inputMode="decimal"
                data-testid="simulation-rate"
                [label]="'association.savings.simulation.scenarioRate' | translate"
                [hint]="'association.savings.simulation.scenarioHint' | translate"
                [control]="form.controls.scenarioRate"
              />
            </div>
            <div class="actions">
              <bba-button
                type="submit"
                variant="filled"
                icon="trending_up"
                data-testid="simulate"
                [label]="'association.savings.simulation.run' | translate"
                [loading]="running()"
              />
            </div>
          </form>
          @if (failure(); as failure) {
            <div class="form-error" role="alert" data-testid="simulation-error">
              <mat-icon aria-hidden="true">error</mat-icon>
              <span>{{ failure.key | translate: failure.params }}</span>
            </div>
          }
          @if (result(); as result) {
            <bba-banner tone="info" data-testid="simulation-stored">{{
              'association.savings.simulation.nothingStored' | translate
            }}</bba-banner>
            <bba-key-value data-testid="simulation-result" [items]="items()" />
          }
        </div>
      }
    </div>
  `,
  styles: `
    .toggle {
      all: unset;
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      cursor: pointer;
      color: var(--accent-text);
      font-weight: var(--font-weight-semibold);
      &:focus-visible {
        outline: 2px solid var(--focus-ring);
        outline-offset: 2px;
        border-radius: var(--radius-sm);
      }
    }
    .panel {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin-top: var(--space-3);
    }
    .note {
      margin: 0;
    }
    .row {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 14rem), 1fr));
      gap: var(--space-3);
    }
    .actions {
      margin-top: var(--space-3);
    }
  `
})
export class YieldSimulation {
  readonly memberId = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly open = signal(false);
  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly result = signal<YieldSimulationResponse | null>(null);
  protected readonly form = new FormGroup({
    year: new FormControl(todayInGuatemala().slice(0, 4), {
      nonNullable: true,
      validators: [Validators.required, Validators.pattern(/^\d{4}$/)]
    }),
    scenarioRate: new FormControl('', { nonNullable: true })
  });

  protected readonly items = computed<KeyValueItem[]>(() => {
    const r = this.result();
    if (!r) return [];
    const t = (key: string) => this.translate.instant(`association.savings.simulation.${key}`) as string;
    const money = (cents: number) => `Q ${formatMoney(cents)}`;
    return [
      { label: t('year'), value: String(r.year) },
      {
        label: t('rate'),
        value: `${bpsToPercent(r.rateBps)} %`,
        tag: { tone: r.rateSource === 'AGREEMENT' ? 'success' : 'warning', label: t(`source.${r.rateSource}`), testId: 'simulation-source' }
      },
      { label: t('through'), value: formatDate(r.through) },
      { label: t('days'), value: `${r.daysCounted} / ${r.daysInYear}` },
      { label: t('sum'), value: money(r.sumOfDailyBalances) },
      { label: t('average'), value: money(r.averageBalance) },
      { label: t('yield'), value: money(r.yieldAmount) },
      { label: t('reserve'), value: money(r.reserve) },
      { label: t('share'), value: money(r.memberShare) }
    ];
  });

  protected async simulate(): Promise<void> {
    if (this.running()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const scenario = parsePercent(raw.scenarioRate);
    if (scenario === null) this.form.controls.scenarioRate.setErrors({ pattern: true });
    if (this.form.invalid) return;
    this.running.set(true);
    this.failure.set(null);
    try {
      this.result.set(
        await firstValueFrom(
          this.api.simulateAssociationSavingsYield(
            { path: { id: this.memberId() } },
            { year: Number(raw.year), ...(scenario ? { scenarioRateBps: scenario } : {}) }
          )
        )
      );
    } catch (error) {
      this.result.set(null);
      const failure = toApiError(error);
      if (failure.code === 'ASO_RATE_UNDEFINED') {
        this.failure.set({ key: 'association.savings.simulation.undefinedRate', params: { year: failure.params['year'] ?? raw.year } });
      } else if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
    } finally {
      this.running.set(false);
    }
  }
}
