import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { RateAgreementResponse, RatesResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { bpsToPercent } from '../members/member-rules';
import { RateDialog } from './rate-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rates: RatesResponse };

const ISO = /^\d{4}-\d{2}-\d{2}$/;

/**
 * "Tabla de tasas" (UC-ASO-011): the rate each of the five bands holds on a date (today by default, `?fecha=`), with "Por definir"
 * for a band no agreement has set (it cannot be formalised, BR-ASO-010), and the whole history of the Board's agreements, newest
 * first, each with its act and reason. Only who holds `association_policy.update` (the Board) sees "Registrar acuerdo" (UC-ASO-012).
 */
@Component({
  selector: 'bba-rates-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    FiltersBarComponent,
    DateInputComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.rates.title' | translate" [subtitle]="'association.rates.subtitle' | translate">
      <div actions>
        @if (session.can('association_policy.update')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-rate"
            [label]="'association.rates.new' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="record()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="!!dateFilter()" (clear)="clearDate()">
      <bba-date-input class="date" name="fecha" [label]="'association.rates.at' | translate" [control]="at" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.rates.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (rates(); as rates) {
          <bba-card [heading]="'association.rates.inForce' | translate: { date: shown(rates.date) }">
            <bba-table data-testid="rates-in-force" [label]="'association.rates.inForce' | translate: { date: shown(rates.date) }">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.rates.fields.band' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.rates.fields.rate' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.rates.fields.effectiveOn' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.rates.fields.actReference' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (group of groups(); track group.key) {
                  <tr class="group" data-testid="band-group">
                    <th scope="colgroup" colspan="4">{{ 'association.rates.group.' + group.key | translate }}</th>
                  </tr>
                  @for (band of group.bands; track band.band) {
                    <tr [attr.data-band]="band.band">
                      <th scope="row">{{ 'association.rates.band.' + band.band | translate }}</th>
                      <td class="num" data-testid="band-rate">
                        @if (band.rateBps === null || band.rateBps === undefined) {
                          <bba-status-tag tone="warning" [label]="'association.rates.undefined' | translate" />
                        } @else {
                          {{ percent(band.rateBps) }}
                        }
                      </td>
                      <td class="hide-sm">{{ band.effectiveOn ? shown(band.effectiveOn) : '—' }}</td>
                      <td class="hide-sm">{{ band.actReference ?? '—' }}</td>
                    </tr>
                  }
                }
              </tbody>
            </bba-table>
            @if (hasUndefined()) {
              <bba-banner tone="info" data-testid="undefined-note">{{ 'association.rates.undefinedNote' | translate }}</bba-banner>
            }
          </bba-card>

          <bba-card [heading]="'association.rates.history' | translate">
            @if (rates.history.length === 0) {
              <p class="text-secondary" data-testid="no-history">{{ 'association.rates.noHistory' | translate }}</p>
            } @else {
              <bba-table data-testid="rate-history" [label]="'association.rates.history' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.rates.fields.effectiveOn' | translate }}</th>
                    <th scope="col">{{ 'association.rates.fields.band' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.rates.fields.rate' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.rates.fields.previous' | translate }}</th>
                    <th scope="col">{{ 'association.rates.fields.actReference' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.rates.fields.reason' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.rates.fields.recordedAt' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rates.history; track row.id) {
                    <tr [attr.data-band]="row.band">
                      <th scope="row" class="cell-nowrap">{{ shown(row.effectiveOn) }}</th>
                      <td>{{ 'association.rates.band.' + row.band | translate }}</td>
                      <td class="num">{{ row.rateBps == null ? ('association.rates.undefined' | translate) : percent(row.rateBps) }}</td>
                      <td class="num hide-sm">{{ row.previousBps == null ? '—' : percent(row.previousBps) }}</td>
                      <td>{{ row.actReference }}</td>
                      <td class="hide-sm">{{ row.reason }}</td>
                      <td class="hide-sm cell-nowrap">{{ instant(row) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>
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
    .date {
      flex: 0 0 14rem;
    }
    .group th {
      padding-block: var(--space-2);
      background: var(--bg-sunken);
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-semibold);
      text-align: left;
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class RatesPage implements OnInit {
  readonly fecha = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly at = new FormControl(todayInGuatemala(), { nonNullable: true });
  private generation = 0;

  protected readonly dateFilter = computed(() => (ISO.test(this.fecha() ?? '') ? this.fecha()! : null));
  protected readonly rates = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.rates : null;
  });
  /** The loan bands and, apart, the savings yield (it is not a loan rate): ASO-20. */
  protected readonly groups = computed(() => {
    const bands = this.rates()?.bands ?? [];
    const loans = bands.filter((band) => band.band !== 'RENDIMIENTO_AHORRO');
    const savings = bands.filter((band) => band.band === 'RENDIMIENTO_AHORRO');
    return [{ key: 'loans', bands: loans }, ...(savings.length > 0 ? [{ key: 'savings', bands: savings }] : [])];
  });
  protected readonly hasUndefined = computed(() => this.rates()?.bands.some((band) => band.rateBps == null) ?? false);

  constructor() {
    effect(() => {
      this.dateFilter();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.at.setValue(this.dateFilter() ?? todayInGuatemala(), { emitEvent: false });
    this.at.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value === '' || ISO.test(value))
        void this.router.navigate([], { queryParams: { fecha: value || null }, queryParamsHandling: 'merge' });
    });
  }

  protected percent(bps: number): string {
    return `${bpsToPercent(bps)} %`;
  }

  protected shown(iso: string): string {
    return formatDate(iso);
  }

  protected instant(row: RateAgreementResponse): string {
    return formatInstant(row.recordedAt);
  }

  protected clearDate(): void {
    this.at.setValue(todayInGuatemala(), { emitEvent: false });
    void this.router.navigate([], { queryParams: { fecha: null }, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const rates = await firstValueFrom(this.api.getAssociationRates({ query: { date: this.dateFilter() ?? todayInGuatemala() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', rates });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-012: the new agreement shows in the table and the history at once. */
  protected async record(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<RateDialog, void, RateAgreementResponse>(RateDialog, { ...dialogSize('md'), autoFocus: 'first-tabbable' })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('association.rates.dialog.saved');
      await this.reload();
    });
  }
}
