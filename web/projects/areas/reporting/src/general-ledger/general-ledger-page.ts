import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { GeneralLedgerResponse, LedgerLine } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { FinApi } from '@bba/api/fin';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { DateRangePage, PRINT_MAX_ROWS } from '../shared/date-range-page';
import { Loader } from '../shared/loader';
import { firstOfYear } from '../shared/months';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

interface Ledger {
  readonly account: GeneralLedgerResponse['account'];
  readonly opening: number;
  readonly items: LedgerLine[];
  readonly totals: GeneralLedgerResponse['totals'];
  readonly next: string | null;
}

const SIZE = 100;
const ACCOUNTS_PAGE = 200;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * The general ledger of one account (UC-FIN-003): its balance before the range, every movement with the balance after it, and the
 * totals. A range stays inside one fiscal year (BR-FIN-007). Further pages follow the API's cursor; printing loads the rest first.
 * The account and the range are in the URL (`?cuenta=<id>&desde=2026-01-01&hasta=2026-11-19`); the range defaults to this year up
 * to today. Choosing an account reads the chart, which needs `account.read`.
 */
@Component({
  selector: 'bba-general-ledger-page',
  imports: [
    ReportHeaderComponent,
    ComboboxComponent,
    DateInputComponent,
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
  readonly cuenta = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly coa = inject(CoaApi);
  protected readonly session = inject(SessionStore);

  protected readonly oneYear = true;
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
    const accountId = this.accountId();
    return accountId && !this.problem() ? { path: 'general-ledger', query: { accountId, from: this.from(), to: this.to() } } : null;
  });
  protected readonly printRange = computed(() => {
    const account = this.ledger()?.account;
    return account ? `${account.code} ${account.name} · ${this.rangeText()}` : this.rangeText();
  });
  protected readonly prepare = (): Promise<boolean> => this.loadAll();
  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  protected amount = amountOrDash;

  constructor() {
    super();
    effect(() => {
      this.accountId();
      this.from();
      this.to();
      untracked(() => void this.reload());
    });
  }

  override ngOnInit(): void {
    super.ngOnInit();
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Typing in the box empties the choice (null) before another is picked: only a choice, or an emptied box, changes the book.
      if (value !== null || this.accountId() !== null) this.navigate({ cuenta: value });
    });
    if (this.session.can('account.read')) void this.loadAccounts();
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
        query: { accountId: this.accountId()!, from: this.from(), to: this.to(), size: SIZE, ...(cursor ? { cursor } : {}) }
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
