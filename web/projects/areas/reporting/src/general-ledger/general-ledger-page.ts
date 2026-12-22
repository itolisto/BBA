import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { GeneralLedgerBookResponse, GeneralLedgerResponse, LedgerBlock, LedgerLine } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { FinApi } from '@bba/api/fin';
import { SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { DateRangePage, PRINT_MAX_ROWS } from '../shared/date-range-page';
import { type DimensionParams, DimensionFilterComponent, dimensionQuery } from '../shared/dimension-filter';
import { Loader } from '../shared/loader';
import { firstOfYear } from '../shared/months';
import { bookRows, codesProblem } from './ledger-book';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

interface Ledger {
  readonly account: GeneralLedgerResponse['account'];
  readonly opening: number;
  readonly items: LedgerLine[];
  readonly totals: GeneralLedgerResponse['totals'];
  readonly next: string | null;
}

/** The blocks of the general ledger of many accounts on screen, and the cursor of the next page. */
interface Book {
  readonly blocks: LedgerBlock[];
  readonly next: string | null;
}

/**
 * "Una cuenta" (UC-FIN-003), "Todas las cuentas" (every posting account, `accounts=ALL`), "Con saldo o movimiento" (the accounts
 * with an opening or a line, the former "Todas las cuentas") or "Rango de cuentas" (UC-FIN-010, A6).
 */
export type LedgerScope = 'account' | 'all' | 'activity' | 'range';

const SCOPES: readonly LedgerScope[] = ['account', 'all', 'activity', 'range'];
/** The scope in the URL (`?alcance=`): absent for one account. An old `todas` link now shows the superset, idle blocks included. */
const SCOPE_PARAM: Record<LedgerScope, string | null> = { account: null, all: 'todas', activity: 'movimiento', range: 'rango' };
const SIZE = 100;
const ACCOUNTS_PAGE = 200;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/**
 * The general ledger (UC-FIN-003 and UC-FIN-010). With the scope "Una cuenta": one account's balance before the range, every
 * movement with the balance after it, and the totals; choosing the account reads the chart, which needs `account.read`. With "Todas
 * las cuentas" or "Rango de cuentas" (codes from and to; a grouping code as the end takes its descendants, BR-FIN-011): a block per
 * account with "Saldo anterior", its lines and "Totales · saldo final", a block cut by a page going on as "(continuación) · saldo
 * trasladado". A range stays inside one fiscal year (BR-FIN-007). Further pages follow the API's cursor; printing loads the rest
 * first, up to [PRINT_MAX_ROWS]. Everything is in the URL (`?cuenta=<id>&desde=2026-01-01&hasta=2026-11-19`, or
 * `?alcance=rango&codigoDesde=111&codigoHasta=112&...`); the range defaults to this year up to today.
 */
@Component({
  selector: 'bba-general-ledger-page',
  imports: [
    ReportHeaderComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    SelectComponent,
    DimensionFilterComponent,
    StatusTagComponent,
    TableComponent,
    ButtonComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './general-ledger-page.html',
  styleUrl: './general-ledger-page.scss'
})
export class GeneralLedgerPage extends DateRangePage implements OnInit {
  protected readonly origin = inject(OriginNav);
  /** "Volver a <the page that sent the person here>" (UX-2); none when the page was reached from the menu or a bookmark. Read once. */
  protected readonly arrivedFrom = this.origin.arrived();
  readonly cuenta = input<string | undefined>();
  readonly alcance = input<string | undefined>();
  readonly codigoDesde = input<string | undefined>();
  readonly codigoHasta = input<string | undefined>();
  /** The dimension filters of BR-FIN-016, in the URL (`?region=&sucursal=&centro=&linea=`). */
  readonly region = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly coa = inject(CoaApi);
  protected readonly session = inject(SessionStore);

  protected readonly oneYear = true;
  protected readonly scope = computed<LedgerScope>(() => SCOPES.find((scope) => SCOPE_PARAM[scope] === this.alcance()) ?? 'account');
  protected readonly scopeControl = new FormControl<string | null>('account');
  protected readonly scopes = computed<SelectOption[]>(() =>
    SCOPES.map((scope) => ({ value: scope, label: this.translate.instant(`reporting.generalLedger.scope.${scope}`) as string }))
  );
  protected readonly codeFromControl = new FormControl('', { nonNullable: true });
  protected readonly codeToControl = new FormControl('', { nonNullable: true });
  /** The range of codes of the URL; both empty for every account. */
  protected readonly codes = computed(() =>
    this.scope() === 'range'
      ? { accountFrom: this.codigoDesde() ?? '', accountTo: this.codigoHasta() ?? '' }
      : { accountFrom: '', accountTo: '' }
  );
  protected readonly dimensions = computed<DimensionParams>(() => ({
    region: this.region() ?? null,
    sucursal: this.sucursal() ?? null,
    centro: this.centro() ?? null,
    linea: this.linea() ?? null
  }));
  /** Whether a dimension filter applies: the opening, balances and totals are then those of the matching lines (BR-FIN-016). */
  protected readonly filtered = computed(() => Object.keys(dimensionQuery(this.dimensions())).length > 0);
  protected readonly codesProblem = computed(() => codesProblem(this.codes().accountFrom, this.codes().accountTo));
  protected readonly bookLoader = new Loader<Book>();
  protected readonly book = computed(() => {
    const load = this.bookLoader.load();
    return load.state === 'ready' ? load.data : null;
  });
  private readonly bookQuery = computed(() => {
    const { accountFrom, accountTo } = this.codes();
    return {
      from: this.from(),
      to: this.to(),
      ...dimensionQuery(this.dimensions()),
      ...(accountFrom ? { accountFrom } : {}),
      ...(accountTo ? { accountTo } : {}),
      ...(this.scope() === 'all' ? { accounts: 'ALL' as const } : {})
    };
  });
  protected readonly accountId = computed(() => (UUID.test(this.cuenta() ?? '') ? this.cuenta()! : null));
  protected readonly account = new FormControl<string | null>(null);
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly loader = new Loader<Ledger>();
  protected readonly ledger = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly loadingMore = signal(false);
  protected readonly csv = computed<CsvRequest | null>(() => {
    if (this.problem()) return null;
    if (this.scope() !== 'account') return this.codesProblem() ? null : { path: 'general-ledger-book', query: this.bookQuery() };
    const accountId = this.accountId();
    return accountId
      ? { path: 'general-ledger', query: { accountId, from: this.from(), to: this.to(), ...dimensionQuery(this.dimensions()) } }
      : null;
  });
  protected readonly printRange = computed(() => {
    if (this.scope() !== 'account') {
      const { accountFrom, accountTo } = this.codes();
      const codes = accountFrom || accountTo ? `${accountFrom || '…'} – ${accountTo || '…'} · ` : '';
      return `${this.translate.instant(`reporting.generalLedger.scope.${this.scope()}`) as string} · ${codes}${this.rangeText()}`;
    }
    const account = this.ledger()?.account;
    return account ? `${account.code} ${account.name} · ${this.rangeText()}` : this.rangeText();
  });
  protected readonly prepare = (): Promise<boolean> => (this.scope() === 'account' ? this.loadAll() : this.loadWholeBook());
  protected readonly loadingMoreBook = signal(false);
  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  protected amount = amountOrDash;

  constructor() {
    super();
    effect(() => {
      this.scope();
      this.accountId();
      this.bookQuery();
      this.dimensions();
      this.from();
      this.to();
      untracked(() => void this.reload());
    });
    effect(() => this.scopeControl.setValue(this.scope(), { emitEvent: false }));
    effect(() => this.codeFromControl.setValue(this.codigoDesde() ?? '', { emitEvent: false }));
    effect(() => this.codeToControl.setValue(this.codigoHasta() ?? '', { emitEvent: false }));
  }

  override ngOnInit(): void {
    super.ngOnInit();
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Typing in the box empties the choice (null) before another is picked: only a choice, or an emptied box, changes the book.
      if (value !== null || this.accountId() !== null) this.navigate({ cuenta: value });
    });
    this.scopeControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const scope = (value ?? 'account') as LedgerScope;
      this.navigate({ alcance: SCOPE_PARAM[scope], ...(scope === 'range' ? {} : { codigoDesde: null, codigoHasta: null }) });
    });
    // A code reaches the URL once typed (an emptied box removes it); one the API would refuse is said on the screen.
    this.codeFromControl.valueChanges
      .pipe(debounceTime(300), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ codigoDesde: value.trim() || null }));
    this.codeToControl.valueChanges
      .pipe(debounceTime(300), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ codigoHasta: value.trim() || null }));
    if (this.session.can('account.read')) void this.loadAccounts();
  }

  protected setDimensions(params: DimensionParams): void {
    this.navigate({ ...params });
  }

  protected defaultFrom(): string {
    return firstOfYear(this.today);
  }

  protected defaultTo(): string {
    return this.today;
  }

  /** The posting accounts of the chart for the picker; a failure only leaves it without options. */
  private async loadAccounts(): Promise<void> {
    try {
      const options: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { page, size: ACCOUNTS_PAGE } }));
        for (const account of answer.items) {
          if (account.role === 'POSTING') options.push({ value: account.id, code: account.code, label: account.name });
        }
        if (!answer.page.hasNext) break;
      }
      this.accounts.set(options);
      // The account of the URL shows in the box once its name is known.
      this.account.setValue(this.accountId(), { emitEvent: false });
    } catch {
      this.accounts.set([]);
    }
  }

  protected async reload(): Promise<void> {
    if (this.scope() !== 'account') {
      this.loader.idle();
      if (this.problem() || this.codesProblem()) return this.bookLoader.idle();
      await this.bookLoader.run(async () => {
        const answer = await this.bookPage(null);
        return { blocks: answer.items, next: answer.page.nextCursor ?? null };
      });
      return;
    }
    this.bookLoader.idle();
    if (!this.accountId() || this.problem()) return this.loader.idle();
    await this.loader.run(async () => {
      const answer = await this.page(null);
      return {
        account: answer.account,
        opening: answer.opening,
        items: answer.items,
        totals: answer.totals,
        next: answer.page.nextCursor ?? null
      };
    });
  }

  private page(cursor: string | null): Promise<GeneralLedgerResponse> {
    return firstValueFrom(
      this.api.getGeneralLedger({
        query: {
          accountId: this.accountId()!,
          from: this.from(),
          to: this.to(),
          size: SIZE,
          ...dimensionQuery(this.dimensions()),
          ...(cursor ? { cursor } : {})
        }
      })
    );
  }

  /** The next page, appended; its balances continue the ones on screen. */
  protected async loadMore(): Promise<boolean> {
    const next = this.ledger()?.next;
    if (!next || this.loadingMore()) return false;
    this.loadingMore.set(true);
    try {
      const answer = await this.page(next);
      this.loader.update((ledger) => ({
        ...ledger,
        items: [...ledger.items, ...answer.items],
        totals: answer.totals,
        next: answer.page.nextCursor ?? null
      }));
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    } finally {
      this.loadingMore.set(false);
    }
  }

  private bookPage(cursor: string | null): Promise<GeneralLedgerBookResponse> {
    return firstValueFrom(this.api.getGeneralLedgerBook({ query: { ...this.bookQuery(), size: SIZE, ...(cursor ? { cursor } : {}) } }));
  }

  /** The next page of the book, appended: a block cut by the page before goes on as its first one. */
  protected async loadMoreBook(): Promise<boolean> {
    const next = this.book()?.next;
    if (!next || this.loadingMoreBook()) return false;
    this.loadingMoreBook.set(true);
    try {
      const answer = await this.bookPage(next);
      this.bookLoader.update((book) => ({ blocks: [...book.blocks, ...answer.items], next: answer.page.nextCursor ?? null }));
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    } finally {
      this.loadingMoreBook.set(false);
    }
  }

  /** Before printing the book: every page, or a refusal that says to narrow the dates or the codes (UC-FIN-010 A5). */
  private async loadWholeBook(): Promise<boolean> {
    while (this.book()?.next) {
      if (bookRows(this.book()!.blocks) > PRINT_MAX_ROWS) {
        this.toast.error('reporting.generalLedger.tooLargeToPrint');
        return false;
      }
      if (!(await this.loadMoreBook())) return false;
    }
    return this.book() !== null;
  }

  /** Before printing: the whole range on screen, or a refusal when it is too large to print from here. */
  private async loadAll(): Promise<boolean> {
    while (this.ledger()?.next) {
      if (this.ledger()!.items.length > PRINT_MAX_ROWS) {
        this.toast.error('reporting.common.tooLargeToPrint');
        return false;
      }
      if (!(await this.loadMore())) return false;
    }
    return this.ledger() !== null;
  }
}
