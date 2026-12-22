import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { MonthSavingRow, MonthTotals, SavingResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  FiltersBarComponent,
  KpiTileComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { formatMonth } from '../members/member-rules';
import { PayrollDialog, type PayrollDialogData } from './payroll-dialog';
import {
  SAVING_KINDS,
  SAVING_SORTS,
  SAVING_STATUS_TONE,
  type VoidState,
  isMonth,
  monthDates,
  shiftMonth,
  voidState
} from './savings-rules';
import { confirmVoidSaving } from './void-saving';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: MonthSavingRow[]; hasNext: boolean; total: number; totals: MonthTotals };

const SIZE = 50;

/**
 * "Ahorro por planilla" (UC-ASO-026, UC-ASO-020, UC-ASO-024, UC-ASO-025): the month's savings records, the ones that differ from
 * what the instruction expects first and marked with their reason, with the month's totals. The month, the kind and the sort are in
 * the URL (`?mes=2026-03&tipo=PLANILLA&orden=-number&pagina=2`). Who holds `association_saving.create` records a month's savings for
 * a member and downloads HR's file of what to deduct; who holds `association_saving.void` voids a record recorded by someone else.
 * `?socio=<id>` opens the record form for that member (the member's card), once.
 */
@Component({
  selector: 'bba-savings-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    FiltersBarComponent,
    SelectComponent,
    KpiTileComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.savings.title' | translate" [subtitle]="'association.savings.subtitle' | translate">
      <div actions>
        @if (canCreate()) {
          <bba-button
            variant="outlined"
            icon="download"
            data-testid="download-instructions"
            [label]="'association.savings.download' | translate"
            [loading]="downloading()"
            (clicked)="download()"
          />
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-saving"
            [label]="'association.savings.new' | translate"
            [disabled]="!dates()"
            (clicked)="record(null)"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="!!kindFilter()" (clear)="clearKind()">
      <div class="month">
        <bba-button
          variant="text"
          icon="chevron_left"
          data-testid="month-previous"
          [ariaLabel]="'association.savings.previousMonth' | translate"
          (clicked)="goToMonth(previousMonth())"
        />
        <bba-field
          class="month-field"
          name="mes"
          data-testid="month"
          [label]="'association.savings.month' | translate"
          [hint]="'association.savings.monthHint' | translate"
          [control]="monthControl"
          [maxLength]="7"
        />
        <bba-button
          variant="text"
          icon="chevron_right"
          data-testid="month-next"
          [ariaLabel]="'association.savings.nextMonth' | translate"
          [disabled]="month() >= currentMonth"
          (clicked)="goToMonth(nextMonth())"
        />
      </div>
      <bba-select
        class="filter"
        data-testid="kind-filter"
        [label]="'association.savings.fields.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'association.savings.allKinds' | translate"
      />
    </bba-filters-bar>

    @if (!dates()) {
      <bba-banner tone="info" data-testid="future-month">{{ 'association.savings.futureMonth' | translate }}</bba-banner>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.savings.loading' | translate" />
      }
      @case ('error') {
        @if ($any(load()).error.code === 'AUTH_FORBIDDEN') {
          <bba-empty-state
            icon="lock"
            data-testid="savings-forbidden"
            [title]="'association.savings.forbidden.title' | translate"
            [body]="'association.savings.forbidden.body' | translate"
          />
        } @else {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
      }
      @default {
        @if (totals(); as totals) {
          <div class="tiles" data-testid="totals">
            <bba-kpi-tile
              data-testid="total-ordinary"
              [label]="'association.savings.totals.ordinary' | translate"
              [value]="money(totals.ordinary)"
            />
            <bba-kpi-tile
              data-testid="total-extraordinary"
              [label]="'association.savings.totals.extraordinary' | translate"
              [value]="money(totals.extraordinary)"
            />
            <bba-kpi-tile
              data-testid="total-employer"
              [label]="'association.savings.totals.employer' | translate"
              [value]="money(totals.employer)"
              [caption]="'association.savings.totals.employerNote' | translate"
            />
            <bba-kpi-tile
              data-testid="total-all"
              [label]="'association.savings.totals.all' | translate"
              [value]="money(totals.ordinary + totals.extraordinary + totals.employer)"
              [caption]="'association.savings.totals.note' | translate"
            />
          </div>
        }
        @if ($any(load()).items.length === 0) {
          @if (kindFilter()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearKind()" />
          } @else {
            <bba-empty-state
              icon="savings"
              data-testid="savings-empty"
              [title]="'association.savings.emptyTitle' | translate"
              [body]="'association.savings.emptyBody' | translate: { month: monthText() }"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="saving-count">
            {{ 'association.savings.count' | translate: { count: formatCount($any(load()).total), month: monthText() } }}
          </p>
          <bba-table
            data-testid="savings"
            [stickyFirstColumn]="true"
            [label]="'association.savings.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'association.savings.fields.number' | translate"></th>
                <th bba-sort-header="name" [label]="'association.savings.fields.member' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'association.savings.fields.kind' | translate }}</th>
                <th bba-sort-header="date" class="hide-sm" [label]="'association.savings.fields.date' | translate"></th>
                <th scope="col" class="num">{{ 'association.savings.fields.ordinary' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'association.savings.fields.extraordinary' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'association.savings.fields.employer' | translate }}</th>
                <th bba-sort-header="flagged" [label]="'association.savings.fields.state' | translate"></th>
                <th scope="col" class="actions-col">
                  <span class="sr-only">{{ 'association.savings.fields.actions' | translate }}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              @for (row of $any(load()).items; track row.saving.id) {
                <tr [attr.data-number]="row.saving.number" [attr.data-flagged]="row.saving.flagged">
                  <td class="mono cell-nowrap">{{ row.saving.number }}</td>
                  <th scope="row">
                    <a
                      class="link"
                      data-testid="saving-member"
                      [routerLink]="['/asociacion/socios', row.member.id]"
                      [state]="origin.from()"
                      >{{ row.member.name }}</a
                    >
                    <span class="text-secondary mono code">{{ row.member.number }}</span>
                  </th>
                  <td class="hide-sm">{{ 'association.savings.kind.' + row.saving.kind | translate }}</td>
                  <td class="hide-sm cell-nowrap">{{ shown(row.saving.date) }}</td>
                  <td class="num">{{ money(row.saving.ordinary) }}</td>
                  <td class="num hide-sm">{{ money(row.saving.extraordinary) }}</td>
                  <td class="num hide-sm">{{ money(row.saving.employer) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="saving-status"
                      [tone]="statusTone(row.saving.status)"
                      [label]="'association.savings.status.' + row.saving.status | translate"
                    />
                    @if (row.saving.flagged) {
                      <bba-status-tag data-testid="saving-flagged" tone="warning" [label]="'association.savings.flagged' | translate" />
                    }
                    @if (row.saving.reason) {
                      <p class="text-secondary reason" data-testid="saving-reason">{{ row.saving.reason }}</p>
                    }
                    @if (row.saving.status === 'ANULADO' && row.saving.voidReason) {
                      <p class="text-secondary reason" data-testid="saving-void-reason">
                        {{ 'association.savings.voidedBecause' | translate: { reason: row.saving.voidReason } }}
                      </p>
                    }
                  </td>
                  <td class="actions-col">
                    @if (session.can('association_saving.void')) {
                      @let barred = barredOf(row);
                      @if (barred !== 'NONE') {
                        <bba-button
                          variant="text"
                          tone="warn"
                          icon="block"
                          data-testid="void-saving"
                          [label]="'association.savings.void.action' | translate"
                          [disabled]="barred !== 'OK'"
                          (clicked)="voidSaving(row)"
                        />
                        @if (barred !== 'OK') {
                          <p class="text-secondary reason" data-testid="void-barred">
                            {{ 'association.savings.void.barred.' + barred | translate }}
                          </p>
                        }
                      }
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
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
    .month {
      display: flex;
      align-items: flex-start;
      gap: var(--space-1);
    }
    .month-field {
      flex: 0 0 11rem;
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 12rem), 1fr));
      gap: var(--space-3);
    }
    .count {
      margin: 0;
    }
    .code {
      margin-left: var(--space-2);
    }
    .reason {
      margin: var(--space-1) 0 0;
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
export class SavingsPage implements OnInit {
  readonly mes = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  readonly socio = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly files = inject(FileDownload);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly today = todayInGuatemala();
  protected readonly currentMonth = this.today.slice(0, 7);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly monthControl = new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^\d{4}-(0[1-9]|1[0-2])$/)] });
  protected readonly kindOptions: SelectOption[] = SAVING_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`association.savings.kind.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;
  private opened = false;

  protected readonly month = computed(() => (isMonth(this.mes()) && this.mes()! <= this.currentMonth ? this.mes()! : this.currentMonth));
  protected readonly monthText = computed(() => formatMonth(this.month()));
  protected readonly previousMonth = computed(() => shiftMonth(this.month(), -1));
  protected readonly nextMonth = computed(() => shiftMonth(this.month(), 1));
  protected readonly dates = computed(() => monthDates(this.month(), this.today));
  protected readonly kindFilter = computed(() => ((SAVING_KINDS as readonly string[]).includes(this.tipo() ?? '') ? this.tipo()! : null));
  protected readonly sort = computed(() => ((SAVING_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : null));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly canCreate = computed(() => this.session.can('association_saving.create'));
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly totals = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.totals : null;
  });

  constructor() {
    effect(() => {
      this.month();
      this.kindFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
    // The member's card sends `?socio=`: the form opens for that member once the page is ready, and the address is cleaned.
    effect(() => {
      const member = this.socio();
      if (!member || this.opened || !this.canCreate()) return;
      this.opened = true;
      untracked(() => void this.record(member));
    });
  }

  ngOnInit(): void {
    this.monthControl.setValue(this.month(), { emitEvent: false });
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (isMonth(value) && value !== this.month() && value <= this.currentMonth) this.goToMonth(value);
    });
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected shown(iso: string): string {
    return formatDate(iso);
  }

  protected statusTone(status: string) {
    return SAVING_STATUS_TONE[status] ?? 'neutral';
  }

  protected barredOf(row: MonthSavingRow): VoidState {
    return voidState(row.saving, this.me());
  }

  protected goToMonth(month: string): void {
    this.monthControl.setValue(month, { emitEvent: false });
    this.navigate({ mes: month === this.currentMonth ? null : month, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearKind(): void {
    this.kind.setValue(null, { emitEvent: false });
    this.navigate({ tipo: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>, replaceUrl = false): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge', replaceUrl });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationSavings({
          query: {
            month: this.month(),
            ...(this.kindFilter() ? { kind: this.kindFilter()! as (typeof SAVING_KINDS)[number] } : {}),
            ...(this.sort() ? { sort: this.sort()! } : {}),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation) {
        this.load.set({
          state: 'ready',
          items: answer.items,
          hasNext: answer.page.hasNext,
          total: answer.page.total ?? answer.items.length,
          totals: answer.totals
        });
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-020: for the month on screen (the dialog keeps the date inside it); the record shows in the list at once. */
  protected async record(memberId: string | null): Promise<void> {
    const dates = this.dates();
    if (!dates) return;
    if (memberId) this.navigate({ socio: null }, true);
    const saved = await firstValueFrom(
      this.dialog
        .open<PayrollDialog, PayrollDialogData, SavingResponse>(PayrollDialog, {
          ...dialogSize('md'),
          data: { month: this.month(), today: this.today, memberId },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success(saved.flagged ? 'association.savings.payroll.savedFlagged' : 'association.savings.payroll.saved');
    await this.reload();
  }

  /** UC-ASO-024: HR's file of what to deduct from each associate's pay this month and what the employer contributes. */
  protected async download(): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/association/payroll-instructions/export',
        { month: this.month() },
        'text/csv',
        `instrucciones-planilla-${this.month()}.csv`
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  /** UC-ASO-025: another person than who recorded it, with a reason; the list reloads whatever the answer (a stale version too). */
  protected async voidSaving(row: MonthSavingRow): Promise<void> {
    const done = await confirmVoidSaving(this.confirm, this.api, row.saving, row.member.name);
    if (done) this.toast.success('association.savings.void.done');
    await this.reload();
  }
}
