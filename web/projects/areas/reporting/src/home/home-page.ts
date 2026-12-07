import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { DashboardResponse, Figure } from '@bba/api';
import { SessionStore } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  DateInputComponent,
  ErrorStateComponent,
  KeyValueComponent,
  HeroComponent,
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
import { FIRST_DATE, asOfOf, dashboardQuery, showTodayOnly } from '../dashboards/params';
import { isIsoDate } from '../shared/months';
import { Loader } from '../shared/loader';
import { PendingCardComponent } from './pending-card';

/** One tile of the home page: its label, its formatted value and, for a margin or a ratio, its level. */
interface Tile {
  readonly key: string;
  readonly label: string;
  readonly value: string;
  readonly level?: ReturnType<typeof levelOf>;
}

/**
 * "Inicio", the landing after sign-in (UC-REP-003, with the card "Por atender" of UC-REP-004). Loaded by the shell's root route from
 * `@bba/reporting` (UseCase-REP.md, "Web of slice 11a-2"). The welcome, the warning for a profile with no permission and "Su sesión"
 * moved here from the shell's retired home page. The date is in the URL (`?fecha=`, today by default); the tiles and the card are two
 * requests, each with its own state. A tile the API did not send is not shown (BR-REP-008); the margins and ratios carry their level.
 */
@Component({
  selector: 'bba-home-page',
  imports: [
    HeroComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    KpiTileComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    DateInputComponent,
    PendingCardComponent,
    MonthlyCardComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './home-page.html',
  styleUrl: './home-page.scss'
})
export class HomePage implements OnInit {
  readonly fecha = input<string | undefined>();

  private readonly api = inject(DashboardsApi);
  private readonly store = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_DATE;
  protected readonly me = this.store.me;
  /** The hero's pills: the company and the day (the date of the figures is the filter below, not this one). */
  protected readonly pills = computed(() => {
    const company = this.me()?.tenant.name;
    return [...(company ? [company] : []), formatDate(this.today)];
  });
  protected readonly noAccess = computed(() => this.store.permissions().size === 0);
  protected readonly asOf = computed(() => asOfOf(this.fecha(), this.today));
  protected readonly dateControl = new FormControl('', { nonNullable: true });
  protected readonly loader = new Loader<DashboardResponse>();
  protected readonly answer = computed(() => this.loader.data);
  /** Whether any tile came back: with none, the page is the welcome, "Por atender" and "Su sesión" (UC-REP-003 A1). */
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
  protected readonly facts = computed(() => {
    const me = this.me();
    const t = (key: string) => this.translate.instant(key) as string;
    return [
      { label: t('reporting.home.company'), value: me?.tenant.name ?? null },
      { label: t('reporting.home.user'), value: me?.user.name ?? null },
      { label: t('reporting.home.email'), value: me?.user.email ?? null },
      { label: t('reporting.home.profile'), value: me?.profile?.name ?? null }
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
