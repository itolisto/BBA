import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { DashboardResponse, Figure } from '@bba/api';
import { SessionStore } from '@bba/core';
import {
  DateInputComponent,
  ErrorStateComponent,
  KpiTileComponent,
  SpinnerComponent,
  StatusTagComponent,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { DashboardsApi } from '../dashboards/dashboards-api';
import { plural, levelOf, levelTone, marginText, moneyText, ratioText } from '../dashboards/figures';
import { balanceSheetLink, boardLink, controlCentreLink, incomeStatementLink, payablesLink, receivablesLink } from '../dashboards/links';
import { MonthlyCardComponent } from '../dashboards/monthly-card';
import { ReportHeaderComponent } from '../shared/report-header';
import { FIRST_DATE, asOfOf, dashboardQuery, showTodayOnly } from '../dashboards/params';
import { isIsoDate } from '../shared/months';
import { Loader } from '../shared/loader';

/** One tile of the home page: its label, its formatted value and, for a margin or a ratio, its level. */
interface Tile {
  readonly key: string;
  readonly label: string;
  readonly value: string;
  readonly level?: ReturnType<typeof levelOf>;
}

/**
 * "Inicio ejecutivo" (UC-REP-003), a board since ADR-0024 (1a): what the home page "Inicio" showed until V231's splash became the
 * landing, its full content being round 7's (slice T-DASH). "Por atender" (UC-REP-004) is a page of its own, "Su sesión" is on "Mi
 * cuenta", the warning for a profile with no permission on "Por atender". The date is in the URL (`?fecha=`, today by default). A tile
 * the API did not send is not shown (BR-REP-008); the margins and ratios carry their level. It prints since 2026-12-08 (the user's
 * decision, ADR-0024 stage 5c: as V231's board): the frame's "Imprimir / PDF" runs its report header's print, the legal name and NIT
 * heading the paper; the date, the links and "Ver también" stay off it.
 */
@Component({
  selector: 'bba-executive-home-page',
  imports: [
    ReportHeaderComponent,
    KpiTileComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    DateInputComponent,
    MonthlyCardComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './executive-home-page.html',
  styleUrl: './executive-home-page.scss'
})
export class ExecutiveHomePage implements OnInit {
  readonly fecha = input<string | undefined>();

  private readonly api = inject(DashboardsApi);
  private readonly store = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_DATE;
  protected readonly asOf = computed(() => asOfOf(this.fecha(), this.today));
  protected readonly dateControl = new FormControl('', { nonNullable: true });
  protected readonly loader = new Loader<DashboardResponse>();
  protected readonly answer = computed(() => this.loader.data);
  /** Whether any tile came back: with none, the board says the profile reads none of its figures (UC-REP-003 A1). */
  protected readonly anyTile = computed(() => {
    const a = this.answer();
    return !!a && [a.results, a.liquidity, a.cashAndBanks, a.receivables, a.payables, a.inventory].some((tile) => !!tile);
  });
  /**
   * The date picker is for the tiles: shown while they load or fail, when one came back, and at an earlier date (a tile shown at
   * today may need a code more before it, the stock's value `report.read`: the way back to today stays).
   */
  protected readonly showDate = computed(() => this.loader.load().state !== 'ready' || this.anyTile() || this.asOf() !== this.today);
  /** "Algunas cifras solo se muestran a la fecha de hoy.": a tile shown at today is hidden at this earlier date (BR-REP-008). */
  protected readonly todayOnly = computed(() => showTodayOnly(this.answer(), this.asOf(), this.today));
  protected readonly canPayablesAging = computed(() => this.store.permissions().has('payment.read'));
  protected readonly canStock = computed(() => this.store.permissions().has('stock.read'));
  /** `report.read`: the links to "Junta directiva" and "Centro de control" ("Ver también"). */
  protected readonly canReport = computed(() => this.store.permissions().has('report.read'));
  /** The monthly card's date: none at today, as the tiles' (UC-REP-007 step 2). */
  /** The cut for the printed heading, once the figures are in. */
  protected readonly printRange = computed(() => {
    const answer = this.answer();
    return answer ? (this.translate.instant('reporting.board.asOf', { date: formatDate(answer.asOf) }) as string) : '';
  });
  protected readonly monthlyAsOf = computed(() => dashboardQuery(this.asOf(), this.today).asOf ?? null);

  protected readonly resultTiles = computed<Tile[]>(() => {
    const results = this.answer()?.results;
    if (!results) return [];
    return [
      this.money('netSales', results.netSales),
      this.money('costOfSales', results.costOfSales),
      this.money('operatingExpenses', results.operatingExpenses),
      this.money('result', results.result),
      this.figure('grossMargin', results.grossMarginBp, marginText),
      this.figure('netMargin', results.netMarginBp, marginText)
    ];
  });
  protected readonly liquidityTiles = computed<Tile[]>(() => {
    const liquidity = this.answer()?.liquidity;
    if (!liquidity) return [];
    return [
      this.money('currentAssets', liquidity.currentAssets),
      this.money('inventories', liquidity.inventories),
      this.money('currentLiabilities', liquidity.currentLiabilities),
      this.figure('currentRatio', liquidity.currentRatio, ratioText),
      this.figure('quickRatio', liquidity.quickRatio, ratioText)
    ];
  });

  protected readonly levelTone = levelTone;
  protected readonly moneyText = moneyText;
  protected readonly plural = plural;
  protected readonly incomeStatementLink = incomeStatementLink;
  protected readonly balanceSheetLink = balanceSheetLink;
  protected readonly receivablesLink = receivablesLink;
  protected readonly payablesLink = payablesLink;
  protected readonly boardLink = boardLink();
  protected readonly controlCentreLink = controlCentreLink();

  constructor() {
    effect(() => this.dateControl.setValue(this.asOf(), { emitEvent: false }));
    effect(() => {
      this.asOf();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    // A date reaches the URL only when it is complete and one the API takes; today's leaves the URL bare.
    this.dateControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (!isIsoDate(value) || asOfOf(value, this.today) !== value) return;
      void this.router.navigate([], { queryParams: { fecha: value === this.today ? null : value }, queryParamsHandling: 'merge' });
    });
  }

  protected reload(): Promise<void> {
    const asOf = this.asOf();
    return this.loader.run(() => firstValueFrom(this.api.dashboard(asOf, this.today)));
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  private money(key: string, cents: number): Tile {
    return { key, label: this.translate.instant(`reporting.figures.${key}`) as string, value: moneyText(cents) };
  }

  private figure(key: string, figure: Figure, text: (basisPoints: number | null | undefined) => string): Tile {
    return { key, label: this.translate.instant(`reporting.figures.${key}`) as string, value: text(figure.value), level: levelOf(figure) };
  }
}
