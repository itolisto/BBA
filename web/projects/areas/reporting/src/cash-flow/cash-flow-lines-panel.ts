import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogClose, MatDialogContent, MatDialogTitle } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { CashFlowEntry, CashFlowLinesResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { type ApiError, FileDownload, SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  type ToggleOption,
  formatCount,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { Bucket, Direction } from './cash-flow-rows';

/** What the statement hands the panel: one month and one figure, as UC-FIN-012 asks for it. */
export interface CashFlowLinesData {
  readonly year: number;
  readonly month: number;
  readonly bucket: Bucket;
  readonly rubroId?: string;
  readonly direction?: Direction;
  /** The figure's name, already translated: "Cobros de clientes", "Sin clasificar". */
  readonly title: string;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

const PAGE = 50;

/**
 * The movements behind a figure of the cash-flow statement (UC-FIN-012), in a side panel (`drawerSize`, components.md): the figure's
 * totals, a filter for the inflows or the outflows, and the month's entries with their counterpart lines, the ones that make the
 * figure plain and the others in grey. A page of fifty at a time ("Cargar más"); the CSV is the same query. Whoever may read the
 * journal gets the entry's number as a link.
 */
@Component({
  selector: 'bba-cash-flow-lines-panel',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatDialogClose,
    RouterLink,
    BannerComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title class="head">
      <span class="heading">
        <span class="title" data-testid="lines-title">{{ data.title }}</span>
        <span class="text-secondary period" data-testid="lines-period">{{ period() }}</span>
      </span>
      <bba-button variant="icon" icon="close" [ariaLabel]="'reporting.cashFlow.lines.close' | translate" mat-dialog-close />
    </h2>
    <mat-dialog-content>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'reporting.cashFlow.lines.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" [compact]="true" (retry)="reload()" />
        }
        @default {
          @if (totals(); as totals) {
            <dl class="summary" data-testid="lines-totals">
              <div>
                <dt>{{ 'reporting.cashFlow.lines.entries' | translate }}</dt>
                <dd data-testid="lines-entries">{{ formatCount(totals.entries) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.cashFlow.lines.inflow' | translate }}</dt>
                <dd data-testid="lines-inflow">{{ formatMoney(totals.inflow) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.cashFlow.lines.outflow' | translate }}</dt>
                <dd data-testid="lines-outflow">{{ formatMoney(-totals.outflow) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.cashFlow.lines.net' | translate }}</dt>
                <dd data-testid="lines-net">{{ formatMoney(totals.net) }}</dd>
              </div>
            </dl>
          }
        }
      }
      <bba-button-toggle-group
        class="direction"
        data-testid="lines-direction"
        [label]="'reporting.cashFlow.lines.direction' | translate"
        [options]="directionOptions()"
        [selected]="direction() ? [direction()!] : []"
        (selectedChange)="chooseDirection($event)"
      />
      @if (load().state === 'ready') {
        @if (entries().length === 0) {
          <bba-empty-state
            icon="receipt_long"
            [title]="'reporting.cashFlow.lines.emptyTitle' | translate"
            [body]="'reporting.cashFlow.lines.emptyBody' | translate"
          />
        } @else {
          <ol class="entries" data-testid="lines-list">
            @for (entry of entries(); track entry.entryId) {
              <li class="entry" [attr.data-entry]="entry.number">
                <div class="entry-head">
                  <span class="text-secondary">{{ formatDate(entry.date) }}</span>
                  @if (canOpenEntries) {
                    <a
                      class="link mono"
                      [state]="origin.from()"
                      [routerLink]="['/contabilidad/partidas', entry.entryId]"
                      mat-dialog-close
                      >{{ entry.number }}</a
                    >
                  } @else {
                    <span class="link mono">{{ entry.number }}</span>
                  }
                  <span class="text-secondary mono type">{{ entry.type }}</span>
                  @if (entry.status === 'VOIDED') {
                    <bba-status-tag tone="neutral" [label]="'reporting.cashFlow.lines.voided' | translate" />
                  }
                  <span class="cash" [attr.data-testid]="'lines-cash'">{{ formatMoney(entry.cashAmount) }}</span>
                </div>
                @if (entry.concept) {
                  <p class="concept">{{ entry.concept }}</p>
                }
                <table class="counterparts">
                  <caption class="sr-only">
                    {{
                      'reporting.cashFlow.lines.counterparts' | translate: { number: entry.number }
                    }}
                  </caption>
                  <thead>
                    <tr>
                      <th scope="col">{{ 'reporting.common.account' | translate }}</th>
                      <th scope="col">{{ 'reporting.cashFlow.lines.rubro' | translate }}</th>
                      <th scope="col" class="num">{{ 'reporting.cashFlow.lines.in' | translate }}</th>
                      <th scope="col" class="num">{{ 'reporting.cashFlow.lines.out' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (line of entry.counterparts; track line.lineNo) {
                      <tr [class.outside]="!line.inBucket">
                        <th scope="row">
                          <span class="mono code">{{ line.code }}</span
                          >{{ line.name }}
                        </th>
                        <td>{{ line.rubro?.name ?? ('reporting.cashFlow.noRubro' | translate) }}</td>
                        <td class="num">{{ line.inflow ? formatMoney(line.inflow) : '' }}</td>
                        <td class="num">{{ line.outflow ? formatMoney(-line.outflow) : '' }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </li>
            }
          </ol>
          @if (hasNext()) {
            <div class="more">
              <bba-button
                variant="outlined"
                data-testid="lines-more"
                [label]="'reporting.common.loadMore' | translate"
                [loading]="loadingMore()"
                (clicked)="more()"
              />
            </div>
          }
          @if (moreFailed()) {
            <bba-banner tone="danger">{{ 'reporting.cashFlow.lines.moreFailed' | translate }}</bba-banner>
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button
        variant="outlined"
        icon="download"
        data-testid="lines-csv"
        [label]="'reporting.common.csv' | translate"
        [loading]="downloading()"
        (clicked)="download()"
      />
      <bba-button variant="text" [label]="'reporting.cashFlow.lines.close' | translate" mat-dialog-close />
    </mat-dialog-actions>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: contents;
    }
    .head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .heading {
      display: flex;
      flex-direction: column;
    }
    .period {
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    mat-dialog-content {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .summary {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(7rem, 1fr));
      gap: var(--space-3);
      margin: 0;
    }
    .summary dt {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .summary dd {
      margin: 0;
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .entries {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .entry {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-lg);
    }
    .entry-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-3);
    }
    .number {
      color: var(--accent-text);
      font-weight: var(--font-weight-semibold);
    }
    .cash {
      margin-inline-start: auto;
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .concept {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .counterparts {
      width: 100%;
      border-collapse: collapse;
      font-size: var(--font-size-caption);
    }
    .counterparts th,
    .counterparts td {
      padding: var(--space-1) var(--space-2);
      text-align: start;
      border-top: 1px solid var(--border);
      font-weight: var(--font-weight-regular);
    }
    .counterparts thead th {
      color: var(--text-secondary);
      border-top: 0;
    }
    .counterparts .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .counterparts .code {
      margin-inline-end: var(--space-2);
      color: var(--text-secondary);
    }
    .counterparts .outside {
      color: var(--text-secondary);
    }
    .more {
      display: flex;
      justify-content: center;
    }
    @include bp.down(xs) {
      .counterparts thead {
        display: none;
      }
    }
  `
})
export class CashFlowLinesPanel implements OnInit {
  protected readonly origin = inject(OriginNav);
  protected readonly data = inject<CashFlowLinesData>(MAT_DIALOG_DATA);
  private readonly api = inject(FinApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly canOpenEntries = inject(SessionStore).can('journal.read');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly page = signal<CashFlowLinesResponse | null>(null);
  protected readonly extra = signal<CashFlowEntry[]>([]);
  protected readonly direction = signal<Direction | undefined>(this.data.direction);
  protected readonly loadingMore = signal(false);
  protected readonly moreFailed = signal(false);
  protected readonly downloading = signal(false);
  private generation = 0;

  protected readonly entries = computed(() => [...(this.page()?.items ?? []), ...this.extra()]);
  protected readonly totals = computed(() => this.page()?.totals ?? null);
  protected readonly hasNext = computed(() => this.nextCursor() !== null);
  private readonly nextCursor = signal<string | null>(null);
  protected readonly directionOptions = computed<ToggleOption[]>(() => [
    { value: 'IN', label: this.translate.instant('reporting.cashFlow.lines.onlyIn') as string },
    { value: 'OUT', label: this.translate.instant('reporting.cashFlow.lines.onlyOut') as string }
  ]);
  protected readonly period = computed(() => `${this.translate.instant(`reporting.month.${this.data.month}`) as string} ${this.data.year}`);

  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  protected formatCount = formatCount;

  ngOnInit(): void {
    void this.reload();
  }

  /** The figure the panel shows: the filters of UC-FIN-012, without the paging. */
  private figure() {
    return {
      year: this.data.year,
      month: this.data.month,
      bucket: this.data.bucket,
      ...(this.data.rubroId ? { rubroId: this.data.rubroId } : {}),
      ...(this.direction() ? { direction: this.direction() } : {})
    };
  }

  private query(cursor?: string) {
    return { ...this.figure(), size: PAGE, ...(cursor ? { cursor } : {}) };
  }

  protected chooseDirection(selected: readonly string[]): void {
    this.direction.set(selected.length ? (selected[0] as Direction) : undefined);
    void this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    this.moreFailed.set(false);
    try {
      const page = await firstValueFrom(this.api.getCashFlowLines({ query: this.query() }));
      if (generation !== this.generation) return;
      this.page.set(page);
      this.extra.set([]);
      this.nextCursor.set(page.page.hasNext ? (page.page.nextCursor ?? null) : null);
      this.load.set({ state: 'ready' });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async more(): Promise<void> {
    const cursor = this.nextCursor();
    if (!cursor || this.loadingMore()) return;
    const generation = this.generation;
    this.loadingMore.set(true);
    this.moreFailed.set(false);
    try {
      const page = await firstValueFrom(this.api.getCashFlowLines({ query: this.query(cursor) }));
      if (generation !== this.generation) return;
      this.extra.update((items) => [...items, ...page.items]);
      this.nextCursor.set(page.page.hasNext ? (page.page.nextCursor ?? null) : null);
    } catch {
      this.moreFailed.set(true);
    } finally {
      this.loadingMore.set(false);
    }
  }

  protected async download(): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/reports/cash-flow/lines',
        this.figure() as Record<string, string | number>,
        'text/csv',
        'cash-flow-lines.csv'
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
