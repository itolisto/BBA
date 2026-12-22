import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BookClass, FixedAssetBookResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { type ApiError, FileDownload, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  InfoTipComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PrintHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { cutDate, rateText } from '../asset-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; book: FixedAssetBookResponse };

const BOOK_PATH = '/api/v1/fixed-assets/book';

/**
 * "Libro de activos fijos" (UC-AST-010): the `ACTIVO` assets acquired by a date (today by default, in the URL as `?fecha=`), per
 * class with their subtotals, then what the ledger says of the class's two accounts at that date and the differences, shown and
 * not blocking (decision 5 of the 19 list, BR-AST-012). The ledger's side comes only to a holder of `report.read` (user,
 * 2026-12-07): without it the API sends `ledgerShown` false and no balance, and the page shows the register side and a note. A
 * class appears when it has assets or a balance. "Imprimir" prints the same rows; "Descargar CSV" is the same request as a file,
 * which the API names and audits.
 */
@Component({
  selector: 'bba-asset-book-page',
  imports: [
    PrintHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    DateInputComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="'assets.book.title' | translate"
      [subtitle]="'assets.book.subtitle' | translate: { date: date(day()) }"
      [cut]="'assets.book.cut' | translate: { date: date(day()) }"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'assets.book.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
    </bba-print-header>

    <bba-filters-bar class="no-print" [active]="day() !== today" (clear)="clearFilters()">
      <bba-date-input
        class="date"
        data-testid="book-date"
        [label]="'assets.book.date' | translate"
        [control]="dateControl"
        [max]="today"
        name="fecha"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.book.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (book(); as b) {
          <dl class="summary" data-testid="book-totals">
            <div>
              <dt>{{ 'assets.book.totalCost' | translate }}</dt>
              <dd data-testid="total-cost">{{ money(b.totals.cost) }}</dd>
            </div>
            <div>
              <dt>{{ 'assets.common.accumulated' | translate }}</dt>
              <dd>{{ money(b.totals.accumulated) }}</dd>
            </div>
            <div>
              <dt>{{ 'assets.book.totalBookValue' | translate }}</dt>
              <dd>{{ money(b.totals.bookValue) }}</dd>
            </div>
          </dl>
          @if (shown().length === 0) {
            <bba-empty-state
              data-testid="book-empty"
              icon="menu_book"
              [title]="'assets.book.empty' | translate"
              [body]="'assets.book.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="asset-book" [label]="('assets.book.title' | translate) + ', ' + date(day())">
              <thead>
                <tr>
                  <th scope="col">{{ 'assets.common.code' | translate }}</th>
                  <th scope="col">{{ 'assets.common.asset' | translate }}</th>
                  <th scope="col">{{ 'assets.common.acquisitionDate' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.book.rate' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.common.cost' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.common.accumulated' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.common.bookValue' | translate }}</th>
                </tr>
              </thead>
              @for (group of shown(); track group.class.id) {
                <tbody data-testid="book-class" [attr.data-code]="group.class.code">
                  <tr class="heading">
                    <th scope="colgroup" colspan="7">
                      <span class="mono">{{ group.class.code }}</span> {{ group.class.name }} · {{ rate(group.class.rateBp) }}
                    </th>
                  </tr>
                  @for (asset of group.assets; track asset.id) {
                    <tr data-testid="book-asset" [attr.data-code]="asset.code">
                      <td class="mono cell-nowrap">{{ asset.code }}</td>
                      <td>{{ asset.description }}</td>
                      <td class="cell-nowrap">{{ date(asset.acquisitionDate) }}</td>
                      <td class="num cell-nowrap">{{ rate(asset.rateBp) }}</td>
                      <td class="num cell-nowrap">{{ money(asset.cost) }}</td>
                      <td class="num cell-nowrap">{{ money(asset.accumulated) }}</td>
                      <td class="num cell-nowrap">{{ money(asset.bookValue) }}</td>
                    </tr>
                  }
                  <tr class="subtotal" data-testid="class-subtotal">
                    <th scope="row" colspan="4">{{ 'assets.book.subtotal' | translate }}</th>
                    <td class="num cell-nowrap">{{ money(group.cost) }}</td>
                    <td class="num cell-nowrap">{{ money(group.accumulated) }}</td>
                    <td class="num cell-nowrap">{{ money(group.bookValue) }}</td>
                  </tr>
                  @if (b.ledgerShown) {
                    <tr class="ledger" data-testid="class-ledger">
                      <th scope="row" colspan="4">
                        {{ 'assets.book.ledger' | translate }}
                        <span class="sub">{{ group.assetAccount.code }} · {{ group.accumulatedAccount.code }}</span>
                      </th>
                      <td class="num cell-nowrap">{{ money(group.assetBalance ?? 0) }}</td>
                      <td class="num cell-nowrap">{{ money(group.accumulatedBalance ?? 0) }}</td>
                      <td class="num cell-nowrap">{{ money((group.assetBalance ?? 0) - (group.accumulatedBalance ?? 0)) }}</td>
                    </tr>
                    <tr class="difference" data-testid="class-difference" [attr.data-agrees]="agrees(group)">
                      <th scope="row" colspan="4">
                        {{ 'assets.book.difference' | translate }}
                        <bba-info-tip text="assets.book.differenceTip" [topic]="'assets.book.difference' | translate" />
                        <bba-status-tag
                          [tone]="agrees(group) ? 'success' : 'warning'"
                          [label]="(agrees(group) ? 'assets.book.agrees' : 'assets.book.differs') | translate"
                        />
                      </th>
                      <td class="num cell-nowrap">{{ money(group.costDifference ?? 0) }}</td>
                      <td class="num cell-nowrap">{{ money(group.accumulatedDifference ?? 0) }}</td>
                      <td class="num cell-nowrap">{{ money((group.costDifference ?? 0) - (group.accumulatedDifference ?? 0)) }}</td>
                    </tr>
                  }
                </tbody>
              }
              <tfoot>
                <tr class="total" data-testid="book-total">
                  <th scope="row" colspan="4">{{ 'assets.book.total' | translate }}</th>
                  <td class="num cell-nowrap">{{ money(b.totals.cost) }}</td>
                  <td class="num cell-nowrap">{{ money(b.totals.accumulated) }}</td>
                  <td class="num cell-nowrap">{{ money(b.totals.bookValue) }}</td>
                </tr>
                @if (b.ledgerShown) {
                  <tr class="total" data-testid="book-total-ledger">
                    <th scope="row" colspan="4">{{ 'assets.book.ledger' | translate }}</th>
                    <td class="num cell-nowrap">{{ money(b.totals.assetBalance ?? 0) }}</td>
                    <td class="num cell-nowrap">{{ money(b.totals.accumulatedBalance ?? 0) }}</td>
                    <td class="num cell-nowrap">{{ money((b.totals.assetBalance ?? 0) - (b.totals.accumulatedBalance ?? 0)) }}</td>
                  </tr>
                  <tr class="total" data-testid="book-total-difference">
                    <th scope="row" colspan="4">{{ 'assets.book.totalDifference' | translate }}</th>
                    <td class="num cell-nowrap">{{ money(b.totals.costDifference ?? 0) }}</td>
                    <td class="num cell-nowrap">{{ money(b.totals.accumulatedDifference ?? 0) }}</td>
                    <td class="num cell-nowrap">{{ money((b.totals.costDifference ?? 0) - (b.totals.accumulatedDifference ?? 0)) }}</td>
                  </tr>
                }
              </tfoot>
            </bba-table>
            <p class="text-secondary note" data-testid="book-note">
              {{ (b.ledgerShown ? 'assets.book.note' : 'assets.book.ledgerHidden') | translate }}
            </p>
          }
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
      flex: 0 0 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-6);
      margin: 0;
    }
    .summary dt {
      color: var(--text-secondary);
    }
    .summary dd {
      margin: 0;
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .heading th {
      background: var(--bg-sunken);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      text-align: left;
    }
    .subtotal th,
    .subtotal td,
    .total th,
    .total td {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .subtotal th,
    .ledger th,
    .difference th,
    .total th {
      text-align: right;
    }
    .total th,
    .total td {
      background: var(--bg-sunken);
    }
    .sub {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .note {
      margin: 0;
    }
  `
})
export class BookPage implements OnInit {
  readonly fecha = input<string | undefined>();

  private readonly api = inject(AstApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly book = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.book : null;
  });
  /** The classes with assets or, for a holder of `report.read`, a balance at the date. */
  protected readonly shown = computed(() =>
    (this.book()?.classes ?? []).filter(
      (group) => group.assets.length > 0 || (group.assetBalance ?? 0) !== 0 || (group.accumulatedBalance ?? 0) !== 0
    )
  );
  protected readonly downloading = signal(false);
  protected readonly dateControl = new FormControl('', { nonNullable: true });
  protected readonly day = computed(() => cutDate(this.fecha(), this.today));
  private generation = 0;

  constructor() {
    effect(() => this.dateControl.setValue(this.day(), { emitEvent: false }));
    effect(() => {
      this.day();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    // A date reaches the URL only when it is complete, real and not after today.
    this.dateControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (cutDate(value, this.today) === value) this.navigate(value === this.today ? null : value);
    });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected rate(bp: number): string {
    return rateText(bp);
  }

  protected agrees(group: BookClass): boolean {
    return group.costDifference === 0 && group.accumulatedDifference === 0;
  }

  protected clearFilters(): void {
    this.navigate(null);
  }

  private navigate(fecha: string | null): void {
    void this.router.navigate([], { queryParams: { fecha }, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const book = await firstValueFrom(this.api.getFixedAssetBook({ query: { date: this.day() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', book });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The same request as text/csv; the API names the file and writes `report.export`. */
  protected async download(): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(BOOK_PATH, { date: this.day() }, 'text/csv', `libro-activos-fijos-${this.day()}.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
