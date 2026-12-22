import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { EntrySummaryResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { JrnApi } from '@bba/api/jrn';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { loadPartnerOptions, parsePartner } from './partner-options';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: EntrySummaryResponse[]; hasNext: boolean };

const SIZE = 50;
const ISO = /^\d{4}-\d{2}-\d{2}$/;
const SORTS = ['date', '-date', 'number', '-number'] as const;
const TYPES = ['DI', 'AJ', 'AP', 'RV', 'IN', 'EG', 'TB'] as const;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ACCOUNTS_PAGE = 200;

/**
 * The register of journal entries (UC-JRN-002): newest first by default, filtered by date range, type, account, partner, text and whether
 * voided entries show. Every filter, the sort and the page are in the URL
 * (`?desde=&hasta=&tipo=AJ&cuenta=<id>&socio=SUPPLIER:<id>&q=&anuladas=0&orden=number&pagina=2`), so a view can be shared and reloaded.
 * The account filter needs `account.read` to list the chart; the partner filter (slice 12e, BR-JRN-017) `supplier.read` or
 * `customer.read`; without them the filter is not offered.
 */
@Component({
  selector: 'bba-register-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    InfoTipComponent,
    ButtonComponent,
    DateInputComponent,
    SearchComponent,
    SelectComponent,
    ComboboxComponent,
    SwitchComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './register-page.html',
  styleUrl: './register-page.scss'
})
export class RegisterPage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  /** `?buscar=1`, from "Consultar partidas": the search box takes the cursor when the page opens. */
  readonly buscar = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly socio = input<string | undefined>();
  readonly anuladas = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(JrnApi);
  private readonly coa = inject(CoaApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly customersApi = inject(CliApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly showVoided = new FormControl(true, { nonNullable: true });
  protected readonly type = new FormControl<string | null>(null);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly partner = new FormControl<string | null>(null);
  protected readonly partners = signal<ComboOption[]>([]);
  protected readonly canFilterPartner = this.session.can('supplier.read') || this.session.can('customer.read');
  protected readonly typeOptions: SelectOption[] = TYPES.map((value) => ({
    value,
    label: this.translate.instant(`ledger.entryType.${value}`) as string
  }));
  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : '-date'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly year = Number(todayInGuatemala().slice(0, 4));
  protected readonly typeFilter = computed(() => ((TYPES as readonly string[]).includes(this.tipo() ?? '') ? this.tipo()! : null));
  protected readonly accountFilter = computed(() => (UUID.test(this.cuenta() ?? '') ? this.cuenta()! : null));
  protected readonly partnerFilter = computed(() => parsePartner(this.socio()));
  /** The payroll's menu entry arrives with `?q=PL-`: a view of the entries the payroll generated, with a way out (LED-04). */
  protected readonly payrollView = computed(() => (this.q() ?? '').trim().toUpperCase() === 'PL-');
  protected readonly filtered = computed(
    () =>
      !!(
        this.desde() ||
        this.hasta() ||
        this.q() ||
        this.anuladas() === '0' ||
        this.typeFilter() ||
        this.accountFilter() ||
        this.partnerFilter()
      )
  );

  constructor() {
    effect(() => {
      // Any query parameter that changes reloads the register; the request itself is not a dependency.
      this.desde();
      this.hasta();
      this.q();
      this.anuladas();
      this.typeFilter();
      this.accountFilter();
      this.partnerFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.from.setValue(this.desde() ?? '', { emitEvent: false });
    this.to.setValue(this.hasta() ?? '', { emitEvent: false });
    this.showVoided.setValue(this.anuladas() !== '0', { emitEvent: false });
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    this.showVoided.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ anuladas: value ? null : '0', pagina: null }));
    this.type.setValue(this.typeFilter(), { emitEvent: false });
    this.type.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Typing in the box empties the choice (null) before another is picked: only a choice, or an emptied box, changes the list.
      if (value !== null || this.accountFilter() !== null) this.navigate({ cuenta: value, pagina: null });
    });
    this.partner.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value !== null || this.partnerFilter() !== null) this.navigate({ socio: value, pagina: null });
    });
    if (this.session.can('account.read')) void this.loadAccounts();
    if (this.canFilterPartner) void this.loadPartners();
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  /** The whole chart (two pages today) for the account filter; a failure only leaves the filter without options. */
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
      this.account.setValue(this.accountFilter(), { emitEvent: false });
    } catch {
      this.accounts.set([]);
    }
  }

  /** The partner filter's choices (BR-JRN-017); the partner of the URL shows in the box once its name is known. */
  private async loadPartners(): Promise<void> {
    this.partners.set(
      await loadPartnerOptions(this.session, this.suppliersApi, this.customersApi, (kind) =>
        this.translate.instant(`ledger.partnerKind.${kind}`)
      )
    );
    const chosen = this.partnerFilter();
    this.partner.setValue(chosen ? `${chosen.kind}:${chosen.id}` : null, { emitEvent: false });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === '-date' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.showVoided.setValue(true, { emitEvent: false });
    this.type.setValue(null, { emitEvent: false });
    this.account.setValue(null, { emitEvent: false });
    this.partner.setValue(null, { emitEvent: false });
    this.navigate({ desde: null, hasta: null, q: null, anuladas: null, tipo: null, cuenta: null, socio: null, pagina: null });
  }

  /** The kind of entry a number's prefix says: "Diario" for DI-2026-000418; the prefix itself when the catalogue has no name for it. */
  protected kindOf(number: string): string {
    const prefix = number.split('-')[0];
    const key = `ledger.entryType.${prefix}`;
    const name = this.translate.instant(key) as string;
    return name === key ? prefix : name;
  }

  protected newEntry(): void {
    void this.router.navigate(['/contabilidad/nueva-partida']);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listJournalEntries({
          query: {
            ...(this.desde() ? { from: this.desde() } : {}),
            ...(this.hasta() ? { to: this.hasta() } : {}),
            ...(this.q() ? { q: this.q() } : {}),
            ...(this.anuladas() === '0' ? { status: ['POSTED' as const] } : {}),
            ...(this.typeFilter() ? { type: [this.typeFilter() as (typeof TYPES)[number]] } : {}),
            ...(this.accountFilter() ? { accountId: this.accountFilter()! } : {}),
            ...(this.partnerFilter() ? { partnerKind: this.partnerFilter()!.kind, partnerId: this.partnerFilter()!.id } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
