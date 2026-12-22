import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BoardReportResponse, LogRowResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KpiTileComponent,
  PrintHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type TabLink,
  TabsComponent,
  formatAmount,
  formatDate,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { toneOfStatus } from '../loans/request-rules';
import { type BoardView, type FlagFilter, LOG_SUBJECTS, boardViewOf, flagOf, flagQuery, subjectOf } from './board-rules';
import { LogTable } from './log-table';

type Report = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: BoardReportResponse };
type LogLoad = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rows: LogRowResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Junta Directiva" (UC-ASO-085, 087; BR-ASO-031, BR-ASO-032): the association's own Board report, not `reporting`'s board: the
 * tiles, the alerts first (the flagged rows of the last 30 days), every requested loan with its route and signatures and the log;
 * "Imprimir / PDF" is the browser's print of the page (ADR-0024). Its second tab, "Bitácora", is the whole append-only log, paged,
 * by subject and by flag. The tab, the subject, the flag and the page are in the URL (`?vista=&sujeto=&marca=&pagina=`).
 */
@Component({
  selector: 'bba-board-page',
  imports: [
    BannerComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    KpiTileComponent,
    LogTable,
    PrintHeaderComponent,
    RouterLink,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TabsComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="'association.board.title' | translate"
      [subtitle]="'association.board.subtitle' | translate"
      [label]="'association.documents.print' | translate"
      [cut]="cut()"
      [printable]="view() === 'resumen' && report() !== null"
    />

    <bba-tabs [label]="'association.board.views' | translate" [tabs]="tabs()">
      @if (view() === 'resumen') {
        @switch (reportState().state) {
          @case ('loading') {
            <bba-spinner [label]="'association.board.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="reportError()!" (retry)="loadReport()" />
          }
          @default {
            @if (report(); as report) {
              <section class="tiles" data-testid="board-tiles" [attr.aria-label]="'association.board.tiles.title' | translate">
                <bba-kpi-tile
                  data-testid="tile-requests"
                  [label]="'association.board.tiles.requests' | translate"
                  [value]="count(report.tiles.requests)"
                />
                <bba-kpi-tile
                  data-testid="tile-pending"
                  [label]="'association.board.tiles.pending' | translate"
                  [value]="count(report.tiles.pendingApprovals.total)"
                  [caption]="
                    'association.board.tiles.pendingDetail'
                      | translate
                        : {
                            credits: report.tiles.pendingApprovals.credits,
                            releases: report.tiles.pendingApprovals.releases,
                            exceptions: report.tiles.pendingApprovals.exceptions,
                            lots: report.tiles.pendingApprovals.lotCancellations
                          }
                  "
                />
                <bba-kpi-tile
                  data-testid="tile-capital"
                  [label]="'association.board.tiles.capital' | translate"
                  [value]="money(report.tiles.outstandingCapital)"
                />
                <bba-kpi-tile
                  data-testid="tile-alerts"
                  [label]="'association.board.tiles.alerts' | translate"
                  [value]="count(report.tiles.alerts)"
                />
              </section>

              <section class="block" data-testid="board-alerts" [attr.aria-label]="'association.board.alerts.title' | translate">
                <h2 class="heading">{{ 'association.board.alerts.title' | translate }}</h2>
                @if (report.alerts.length === 0) {
                  <p class="text-secondary" data-testid="alerts-empty">{{ 'association.board.alerts.empty' | translate }}</p>
                } @else {
                  <bba-log-table [rows]="report.alerts" [label]="'association.board.alerts.title' | translate" />
                  @if (report.alertsTruncated) {
                    <bba-banner tone="info" data-testid="alerts-truncated">{{
                      'association.board.alerts.truncated' | translate
                    }}</bba-banner>
                  }
                }
              </section>

              <section class="block" [attr.aria-label]="'association.board.loans.title' | translate">
                <h2 class="heading">{{ 'association.board.loans.title' | translate }}</h2>
                @if (report.loans.length === 0) {
                  <p class="text-secondary" data-testid="loans-empty">{{ 'association.board.loans.empty' | translate }}</p>
                } @else {
                  <bba-table data-testid="board-loans" [stickyFirstColumn]="true" [label]="'association.board.loans.title' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'association.board.loans.folio' | translate }}</th>
                        <th scope="col">{{ 'association.board.loans.member' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'association.board.loans.product' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.board.loans.amount' | translate }}</th>
                        <th scope="col">{{ 'association.board.loans.status' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'association.board.loans.route' | translate }}</th>
                        <th scope="col">{{ 'association.board.loans.signatures' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (loan of report.loans; track loan.id) {
                        <tr [attr.data-folio]="loan.folio" [attr.data-status]="loan.status">
                          <th scope="row" class="cell-nowrap">
                            <a
                              class="link mono"
                              data-testid="board-loan-link"
                              [routerLink]="['/asociacion/solicitudes', loan.id]"
                              [state]="origin.from()"
                              >{{ loan.folio }}</a
                            >
                            @if (loan.loanNumber) {
                              <span class="text-secondary mono number">{{ loan.loanNumber }}</span>
                            }
                          </th>
                          <td>
                            @if (canMembers) {
                              <a
                                class="link"
                                data-testid="board-member-link"
                                [routerLink]="['/asociacion/socios', loan.memberId]"
                                [state]="origin.from()"
                                >{{ loan.memberName }}</a
                              >
                            } @else {
                              {{ loan.memberName }}
                            }
                            <span class="text-secondary mono">{{ loan.memberNumber }}</span>
                          </td>
                          <td class="hide-sm">{{ 'association.simulator.product.' + loan.product | translate }}</td>
                          <td class="num cell-nowrap">{{ money(loan.amount) }}</td>
                          <td>
                            <bba-status-tag [tone]="tone(loan.status)" [label]="'association.requests.status.' + loan.status | translate" />
                          </td>
                          <td class="hide-sm" data-testid="loan-route">
                            @if (loan.route) {
                              {{ 'association.approvals.route.' + loan.route | translate }}
                            }
                          </td>
                          <td>
                            <ul class="signatures" data-testid="loan-signatures">
                              @for (signature of loan.signatures; track signature.seat) {
                                <li [attr.data-seat]="signature.seat">
                                  {{ 'association.requests.seat.' + signature.seat | translate }}
                                  <span class="text-secondary">{{ day(signature.signedAt) }}</span>
                                </li>
                              }
                            </ul>
                          </td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }
              </section>

              <section class="block" data-testid="board-log" [attr.aria-label]="'association.board.fullLog.title' | translate">
                <h2 class="heading">{{ 'association.board.fullLog.latest' | translate: { count: LATEST } }}</h2>
                @if (report.log.length === 0) {
                  <p class="text-secondary" data-testid="log-empty">{{ 'association.board.fullLog.empty' | translate }}</p>
                } @else {
                  <bba-log-table [rows]="report.log.slice(0, LATEST)" [label]="'association.board.fullLog.title' | translate" />
                  <a
                    class="link all-link"
                    data-testid="log-all"
                    routerLink="/asociacion/junta-directiva"
                    [queryParams]="{ vista: 'bitacora' }"
                    >{{ 'association.board.fullLog.all' | translate }}</a
                  >
                }
              </section>
            }
          }
        }
      } @else {
        <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
          <bba-select
            class="filter"
            data-testid="subject-filter"
            [label]="'association.board.filters.subject' | translate"
            [control]="subjectControl"
            [options]="subjectOptions"
            [emptyLabel]="'association.board.filters.allSubjects' | translate"
          />
          <bba-select
            class="filter"
            data-testid="flag-filter"
            [label]="'association.board.filters.flag' | translate"
            [control]="flagControl"
            [options]="flagOptions"
            [emptyLabel]="'association.board.filters.allFlags' | translate"
          />
        </bba-filters-bar>
        @switch (logState().state) {
          @case ('loading') {
            <bba-spinner [label]="'association.board.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="logError()!" (retry)="loadLog()" />
          }
          @default {
            @if (logRows().length === 0) {
              @if (filtered()) {
                <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
              } @else {
                <bba-empty-state
                  icon="history"
                  data-testid="log-page-empty"
                  [title]="'association.board.fullLog.emptyTitle' | translate"
                  [body]="'association.board.fullLog.empty' | translate"
                />
              }
            } @else {
              <bba-log-table
                data-testid="log-rows"
                [rows]="logRows()"
                [label]="'association.board.tabs.bitacora' | translate"
                [paged]="true"
                [page]="page()"
                [hasNext]="logHasNext()"
                (pageChange)="goToPage($event)"
              />
            }
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(15rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .block {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin-top: var(--space-4);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .block p {
      margin: 0;
    }
    .number {
      display: block;
    }
    .all-link {
      align-self: flex-start;
    }
    .signatures {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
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
    @media print {
      .hide-sm {
        display: table-cell;
      }
    }
  `
})
export class BoardPage {
  readonly vista = input<string | undefined>();
  readonly sujeto = input<string | undefined>();
  readonly marca = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  protected readonly canMembers = inject(SessionStore).can('association_member.read');
  /** How many of the log's latest rows the report shows; the rest is the Bitácora tab. */
  protected readonly LATEST = 20;
  private readonly translate = inject(TranslateService);

  protected readonly reportState = signal<Report>({ state: 'loading' });
  protected readonly logState = signal<LogLoad>({ state: 'loading' });
  protected readonly subjectControl = new FormControl<string | null>(null);
  protected readonly flagControl = new FormControl<string | null>(null);
  protected readonly subjectOptions: SelectOption[] = LOG_SUBJECTS.map((value) => ({
    value,
    label: this.translate.instant(`association.board.subjects.${value}`) as string
  }));
  protected readonly flagOptions: SelectOption[] = (['si', 'no'] as const).map((value) => ({
    value,
    label: this.translate.instant(`association.board.filters.flags.${value}`) as string
  }));
  private reportGeneration = 0;
  private logGeneration = 0;

  protected readonly view = computed<BoardView>(() => boardViewOf(this.vista()));
  protected readonly subject = computed(() => subjectOf(this.sujeto()));
  protected readonly flag = computed<FlagFilter>(() => flagOf(this.marca()));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly filtered = computed(() => !!(this.subject() || this.flag()));
  protected readonly report = computed(() => {
    const state = this.reportState();
    return state.state === 'ready' ? state.report : null;
  });
  protected readonly reportError = computed(() => {
    const state = this.reportState();
    return state.state === 'error' ? state.error : null;
  });
  protected readonly logRows = computed(() => {
    const state = this.logState();
    return state.state === 'ready' ? state.rows : [];
  });
  protected readonly logHasNext = computed(() => {
    const state = this.logState();
    return state.state === 'ready' && state.hasNext;
  });
  protected readonly logError = computed(() => {
    const state = this.logState();
    return state.state === 'error' ? state.error : null;
  });
  /** The printed heading's second line: the day the report was made. */
  protected readonly cut = computed(() => {
    const report = this.report();
    return report ? `${report.association} · ${formatDate(report.generatedOn)}` : '';
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const view = this.view();
    return (['resumen', 'bitacora'] as const).map((id) => ({
      id,
      label: this.translate.instant(`association.board.tabs.${id}`) as string,
      route: '/asociacion/junta-directiva',
      queryParams: { vista: id === 'resumen' ? null : id, pagina: null, sujeto: null, marca: null },
      active: view === id
    }));
  });

  constructor() {
    effect(() => {
      if (this.view() === 'resumen') untracked(() => void this.loadReport());
    });
    effect(() => {
      if (this.view() !== 'bitacora') return;
      this.subject();
      this.flag();
      this.page();
      untracked(() => void this.loadLog());
    });
    effect(() => {
      const subject = this.subject();
      const flag = this.flag();
      untracked(() => {
        if (this.subjectControl.value !== subject) this.subjectControl.setValue(subject, { emitEvent: false });
        if (this.flagControl.value !== flag) this.flagControl.setValue(flag, { emitEvent: false });
      });
    });
    this.subjectControl.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe((value) => this.navigate({ sujeto: value || null, pagina: null }));
    this.flagControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.navigate({ marca: value || null, pagina: null }));
  }

  protected money(cents: number): string {
    return formatAmount(cents);
  }
  protected count(value: number): string {
    return String(value);
  }
  protected day(iso: string): string {
    return formatInstant(iso).slice(0, 10);
  }
  protected tone(status: string) {
    return toneOfStatus(status);
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page > 1 ? String(page) : null });
  }
  protected clearFilters(): void {
    this.navigate({ sujeto: null, marca: null, pagina: null });
  }
  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async loadReport(): Promise<void> {
    const generation = ++this.reportGeneration;
    this.reportState.set({ state: 'loading' });
    try {
      const report = await firstValueFrom(this.api.getAssociationBoardReport());
      if (generation === this.reportGeneration) this.reportState.set({ state: 'ready', report });
    } catch (error) {
      if (generation === this.reportGeneration) this.reportState.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadLog(): Promise<void> {
    const generation = ++this.logGeneration;
    this.logState.set({ state: 'loading' });
    try {
      const flagged = flagQuery(this.flag());
      const answer = await firstValueFrom(
        this.api.listAssociationLog({
          query: {
            ...(this.subject() ? { subjectType: this.subject()! } : {}),
            ...(flagged === undefined ? {} : { flagged }),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.logGeneration) this.logState.set({ state: 'ready', rows: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.logGeneration) this.logState.set({ state: 'error', error: toApiError(error) });
    }
  }
}
