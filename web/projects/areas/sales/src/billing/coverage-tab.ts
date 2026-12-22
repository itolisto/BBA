import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { CoverageResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { coverageShort, coverageText, defaultCoverageRange, hoursText } from '../billing-rules';
import type { ExtraDialogData } from './extra-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; coverage: CoverageResponse };
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/**
 * "Cobertura" (UC-BIL-012, A2): for a range within one month (`?desde=&hasta=`, the current month up to today by default), each
 * contract's posts with "Contratadas" (the monthly hours prorated by the range's days), "Verificadas" (shifts and reliefs payroll
 * validated), "Relevos" and "Cobertura" (below 100 % in the warning tone), and the contract's totals; a banner while days of the
 * range are not validated. "Agregar servicio adicional" on a post's row for `billing.prepare` (UC-BIL-001 A1).
 */
@Component({
  selector: 'bba-billing-coverage-tab',
  imports: [
    CardComponent,
    BannerComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    DateInputComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card>
      <bba-filters-bar [active]="filtered()" (clear)="clear()">
        <bba-date-input class="date" name="desde" [label]="'sales.billing.from' | translate" [control]="fromControl" />
        <bba-date-input class="date" name="hasta" [label]="'sales.billing.to' | translate" [control]="toControl" />
      </bba-filters-bar>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.billing.coverage.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @let coverage = $any(load()).coverage;
          <p class="range" data-testid="coverage-range">
            {{ 'sales.billing.coverage.range' | translate: { from: date(coverage.from), to: date(coverage.to) }
            }}<bba-info-tip text="sales.billing.coverage.rangeHint" [topic]="'sales.billing.coverage.rangeTopic' | translate" />
          </p>
          @if (coverage.pendingDays > 0) {
            <bba-banner tone="warning" data-testid="coverage-pending">
              {{ 'sales.billing.coverage.pending' | translate: { count: coverage.pendingDays } }}
            </bba-banner>
          }
          @if (coverage.contracts.length === 0) {
            <bba-empty-state
              data-testid="coverage-empty"
              icon="groups"
              [title]="'sales.billing.coverage.emptyTitle' | translate"
              [body]="'sales.billing.coverage.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="coverage" [label]="'sales.billing.tabs.cobertura' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.billing.coverage.post' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.billing.hours.contracted' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.billing.hours.verified' | translate }}</th>
                  <th scope="col" class="num hide-xs">
                    {{ 'sales.billing.hours.relief' | translate
                    }}<bba-info-tip text="sales.billing.coverage.tip.relief" [topic]="'sales.billing.hours.relief' | translate" />
                  </th>
                  <th scope="col" class="num">
                    {{ 'sales.billing.coverage.coverage' | translate
                    }}<bba-info-tip text="sales.billing.coverage.tip.coverage" [topic]="'sales.billing.coverage.coverage' | translate" />
                  </th>
                  @if (canPrepare) {
                    <th scope="col">
                      <span class="sr-only">{{ 'sales.billing.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              @for (item of coverage.contracts; track item.contract.id) {
                <tbody [attr.data-contract]="item.contract.reference">
                  <tr class="group">
                    <th scope="colgroup" [attr.colspan]="canPrepare ? 6 : 5">
                      <span class="mono">{{ item.contract.reference }}</span> · {{ item.contract.unit }}
                      <span class="sub">{{ item.customer.legalName }} ({{ item.customer.code }})</span>
                    </th>
                  </tr>
                  @for (post of item.posts; track post.line.id) {
                    <tr data-testid="coverage-row" [attr.data-contract]="item.contract.reference" [attr.data-line]="post.line.number">
                      <th scope="row">
                        <span class="mono">{{ post.line.number }}</span> {{ post.line.description ?? '' }}
                        @if (post.line.schedule) {
                          <span class="sub">{{ post.line.schedule }}</span>
                        }
                      </th>
                      <td class="num" data-testid="coverage-contracted">{{ hours(post.contractedHours) }}</td>
                      <td class="num" data-testid="coverage-verified">{{ hours(post.verifiedHours) }}</td>
                      <td class="num hide-xs" data-testid="coverage-relief">{{ hours(post.reliefHours) }}</td>
                      <td class="num cell-nowrap" data-testid="coverage-percent">
                        {{ percent(post.coverage) }}
                        @if (short(post.coverage) === true) {
                          <bba-status-tag tone="warning" [label]="'sales.billing.coverage.short' | translate" />
                        }
                      </td>
                      @if (canPrepare) {
                        <td class="cell-actions">
                          <bba-button
                            variant="text"
                            size="sm"
                            icon="add"
                            data-testid="coverage-add-extra"
                            [label]="'sales.billing.coverage.addExtra' | translate"
                            (clicked)="addExtra.emit({ lineId: post.line.id, workDate: coverage.to })"
                          />
                        </td>
                      }
                    </tr>
                  }
                  <tr class="totals" data-testid="coverage-totals">
                    <th scope="row">{{ 'sales.billing.coverage.totals' | translate }}</th>
                    <td class="num">{{ hours(item.totals.contractedHours) }}</td>
                    <td class="num">{{ hours(item.totals.verifiedHours) }}</td>
                    <td class="num hide-xs">{{ hours(item.totals.reliefHours) }}</td>
                    <td class="num">{{ percent(item.totals.coverage) }}</td>
                    @if (canPrepare) {
                      <td></td>
                    }
                  </tr>
                </tbody>
              }
            </bba-table>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .range {
      margin: var(--space-2) 0;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .sub {
      display: block;
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    .group th {
      background: var(--bg-sunken);
      text-align: start;
    }
    .totals {
      font-weight: var(--font-weight-semibold);
    }
    .cell-actions {
      text-align: end;
    }
    .hide-xs {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class CoverageTab implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly addExtra = output<ExtraDialogData>();

  private readonly api = inject(BilApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly canPrepare = inject(SessionStore).can('billing.prepare');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  private readonly from = computed(() => (ISO.test(this.desde() ?? '') ? this.desde()! : null));
  private readonly to = computed(() => (ISO.test(this.hasta() ?? '') ? this.hasta()! : null));
  protected readonly filtered = computed(() => this.from() !== null || this.to() !== null);

  constructor() {
    effect(() => {
      const from = this.from();
      const to = this.to();
      untracked(() => {
        const fallback = defaultCoverageRange(todayInGuatemala());
        this.fromControl.setValue(from ?? fallback.from, { emitEvent: false });
        this.toControl.setValue(to ?? fallback.to, { emitEvent: false });
        void this.reload();
      });
    });
  }

  ngOnInit(): void {
    this.fromControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('desde', value));
    this.toControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('hasta', value));
  }

  protected hours(thousandths: number): string {
    return hoursText(thousandths);
  }

  protected percent(basisPoints: number | null | undefined): string {
    return coverageText(basisPoints);
  }

  protected short(basisPoints: number | null | undefined): boolean | null {
    return coverageShort(basisPoints);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected clear(): void {
    void this.router.navigate([], { queryParams: { desde: null, hasta: null }, queryParamsHandling: 'merge' });
  }

  /** A date reaches the URL only when complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) {
      void this.router.navigate([], { queryParams: { [name]: value === '' ? null : value }, queryParamsHandling: 'merge' });
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const from = this.from();
    const to = this.to();
    try {
      const coverage = await firstValueFrom(this.api.getBillingCoverage({ query: { ...(from ? { from } : {}), ...(to ? { to } : {}) } }));
      if (generation === this.generation) this.load.set({ state: 'ready', coverage });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
