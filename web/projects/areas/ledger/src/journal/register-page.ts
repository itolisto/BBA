import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import { type EntrySummaryResponse, JrnApi } from '@bba/api';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: EntrySummaryResponse[]; hasNext: boolean };

const SIZE = 50;
const ISO = /^\d{4}-\d{2}-\d{2}$/;
const SORTS = ['date', '-date', 'number', '-number'] as const;

/**
 * The register of journal entries (UC-JRN-002): newest first by default, filtered by date range, text and whether voided entries show.
 * Every filter, the sort and the page are in the URL (`?desde=&hasta=&q=&anuladas=0&orden=number&pagina=2`), so a view can be shared and reloaded.
 */
@Component({
  selector: 'bba-register-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    DateInputComponent,
    SearchComponent,
    SwitchComponent,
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
  readonly anuladas = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(JrnApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly showVoided = new FormControl(true, { nonNullable: true });
  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : '-date'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly year = Number(todayInGuatemala().slice(0, 4));
  protected readonly filtered = computed(() => !!(this.desde() || this.hasta() || this.q() || this.anuladas() === '0'));

  constructor() {
    effect(() => {
      // Any query parameter that changes reloads the register; the request itself is not a dependency.
      this.desde();
      this.hasta();
      this.q();
      this.anuladas();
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
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(field: 'date' | 'number'): void {
    const next = this.sort() === field ? `-${field}` : field;
    this.navigate({ orden: next === '-date' ? null : next, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.showVoided.setValue(true, { emitEvent: false });
    this.navigate({ desde: null, hasta: null, q: null, anuladas: null, pagina: null });
  }

  protected ariaSort(field: 'date' | 'number'): 'ascending' | 'descending' | 'none' {
    if (this.sort() === field) return 'ascending';
    if (this.sort() === `-${field}`) return 'descending';
    return 'none';
  }

  protected open(id: string): void {
    void this.router.navigate(['/contabilidad/partidas', id]);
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
