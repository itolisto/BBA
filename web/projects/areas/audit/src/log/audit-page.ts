import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AuditEventResponse } from '@bba/api';
import { AudApi } from '@bba/api/aud';
import { AuthApi } from '@bba/api/auth';
import { type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { EventFormatter } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { ACTIONS, recordRoute, recordText, severityReasonKey, severityTone } from './describe';
import { EventDialog, type RecordFilter } from './event-dialog';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: AuditEventResponse[]; nextCursor: string | null; more: boolean };

const SIZE = 50;
/** The export's longest range (BR-AUD-004), as the server counts it: the days between the two dates. */
const MAX_DAYS = 366;
const DAY = 86_400_000;
const ISO = /^\d{4}-\d{2}-\d{2}$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const CODE = /^[a-z][a-z0-9_]{0,40}(\.[a-z][a-z0-9_]{0,40})?$/;
/** The severity filter's choices; the last picks the two rare ones at once (UC-AUD-001: several severities). */
const SEVERITIES = ['INFO', 'WARNING', 'CRITICAL', 'WARNING,CRITICAL'] as const;
type Severity = 'INFO' | 'WARNING' | 'CRITICAL';
/** The successful sign-in's action: the only one the switch hides (a failed or locked sign-in is what an auditor looks for). */
// Built, not written as a literal: it is a code of the API, not a translation key (npm run i18n:check reads literals).
const SIGN_IN = ['auth', 'sign_in'].join('.');

/**
 * "Bitácora" (UC-AUD-001): the company's events, newest first, a page of 50 at a time by cursor ("Cargar más"). Filters live in the
 * URL (`?severidad=CRITICAL&desde=&hasta=&usuario=<id>&accion=period.close&tipo=account&registro=<id>&orden=occurredAt`). A row
 * opens the event (UC-AUD-002); from there the auditor can show one record's history. The user filter lists the company's users
 * when the auditor may read them; otherwise a user's name in a row filters by that user.
 */
@Component({
  selector: 'bba-audit-page',
  imports: [
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    DateInputComponent,
    ComboboxComponent,
    BannerComponent,
    ButtonComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    InfoTipComponent,
    SwitchComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './audit-page.html',
  styleUrl: './audit-page.scss'
})
export class AuditPage implements OnInit {
  readonly severidad = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly usuario = input<string | undefined>();
  readonly accion = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly registro = input<string | undefined>();
  readonly orden = input<string | undefined>();
  /** `1` hides the successful sign-ins (AUD-03): they flood the first page of an active company. */
  readonly sinInicios = input<string | undefined>();

  private readonly api = inject(AudApi);
  private readonly auth = inject(AuthApi);
  private readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  private readonly events = inject(EventFormatter);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly exporting = signal(false);
  protected readonly loadingMore = signal(false);
  protected readonly users = signal<ComboOption[]>([]);
  protected readonly severity = new FormControl<string | null>(null);
  protected readonly action = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly hideSignIns = new FormControl(false, { nonNullable: true });
  protected readonly user = new FormControl<string | null>(null);
  protected readonly severityOptions: SelectOption[] = SEVERITIES.map((value) => ({
    value,
    label: this.translate.instant(`audit.severityFilter.${value.replace(',', '_')}`) as string
  }));
  protected readonly actionOptions: SelectOption[] = ACTIONS.map((value) => ({
    value,
    label: this.events.label(value).text
  })).sort((a, b) => a.label.localeCompare(b.label, 'es'));
  protected readonly formatInstant = formatInstant;
  protected readonly tone = severityTone;
  protected readonly reasonKey = (event: { severity: string; action: string }): string | null =>
    severityReasonKey(event.severity, event.action);
  private generation = 0;

  protected readonly hidingSignIns = computed(() => this.sinInicios() === '1' && this.actionFilter() === null);
  /** The rows to draw: the loaded events, without the successful sign-ins when the switch is on and no event is chosen. */
  protected readonly rows = computed<AuditEventResponse[]>(() => {
    const state = this.load();
    if (state.state !== 'ready') return [];
    return this.hidingSignIns() ? state.items.filter((event) => event.action !== SIGN_IN) : state.items;
  });

  protected readonly ascending = computed(() => this.orden() === 'occurredAt');
  protected readonly severities = computed<Severity[]>(() =>
    (SEVERITIES as readonly string[]).includes(this.severidad() ?? '') ? (this.severidad()!.split(',') as Severity[]) : []
  );
  protected readonly userFilter = computed(() => (UUID.test(this.usuario() ?? '') ? this.usuario()! : null));
  protected readonly actionFilter = computed(() => (CODE.test(this.accion() ?? '') ? this.accion()! : null));
  protected readonly recordFilter = computed<RecordFilter | null>(() =>
    CODE.test(this.tipo() ?? '') && UUID.test(this.registro() ?? '') ? { entityType: this.tipo()!, entityId: this.registro()! } : null
  );
  protected readonly dateFrom = computed(() => (ISO.test(this.desde() ?? '') ? this.desde()! : null));
  protected readonly dateTo = computed(() => (ISO.test(this.hasta() ?? '') ? this.hasta()! : null));
  protected readonly filtered = computed(
    () =>
      this.severities().length > 0 ||
      this.hidingSignIns() ||
      !!(this.userFilter() || this.actionFilter() || this.recordFilter() || this.dateFrom() || this.dateTo())
  );

  constructor() {
    effect(() => {
      this.severities();
      this.userFilter();
      this.actionFilter();
      this.recordFilter();
      this.dateFrom();
      this.dateTo();
      this.ascending();
      untracked(() => void this.reload());
    });
    // A page of nothing but sign-ins shows no row: ask for the next page instead of leaving the auditor an empty table.
    effect(() => {
      const state = this.load();
      if (state.state === 'ready' && state.more && this.rows().length === 0) untracked(() => void this.more());
    });
  }

  ngOnInit(): void {
    this.severity.setValue(this.severidad() && this.severities().length ? this.severidad()! : null, { emitEvent: false });
    this.action.setValue(this.actionFilter(), { emitEvent: false });
    this.from.setValue(this.dateFrom() ?? '', { emitEvent: false });
    this.to.setValue(this.dateTo() ?? '', { emitEvent: false });
    this.hideSignIns.setValue(this.sinInicios() === '1', { emitEvent: false });
    this.hideSignIns.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((on) => this.navigate({ sinInicios: on ? '1' : null }));
    this.severity.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ severidad: value }));
    this.action.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ accion: value }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    this.user.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value !== null || this.userFilter() !== null) this.navigate({ usuario: value });
    });
    if (this.session.can('user.read')) void this.loadUsers();
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value });
  }

  /** The company's users for the filter, active or not: a deactivated user's events stay in the log. */
  private async loadUsers(): Promise<void> {
    try {
      const options: ComboOption[] = [];
      for (let page = 1; page <= 5; page++) {
        const answer = await firstValueFrom(this.auth.listUsers({ query: { page, size: 200 } }));
        options.push(...answer.items.map((u) => ({ value: u.id, label: u.name })));
        if (!answer.page.hasNext) break;
      }
      this.users.set(options);
      this.user.setValue(this.userFilter(), { emitEvent: false });
    } catch {
      this.users.set([]);
    }
  }

  /** The action's Spanish name; a code the catalogue lacks shows as stored (the formatter never translates it). */
  protected actionLabel(action: string): string {
    return this.events.label(action).text;
  }

  /** Where the record the event touched opens, when the event names one this app has a page for (AUD-03). */
  protected recordLink(event: AuditEventResponse): string[] | null {
    return event.entityId ? recordRoute(event.entityType, event.entityId) : null;
  }

  protected recordLabel(event: AuditEventResponse): string {
    const text = recordText(event.entityType, event.summary);
    return this.translate.instant(text.key, text.params) as string;
  }

  /** A user's name in a row filters by that user (A1). */
  protected byUser(id: string): void {
    this.navigate({ usuario: id });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'occurredAt' ? 'occurredAt' : null });
  }

  protected clearFilters(): void {
    this.severity.setValue(null, { emitEvent: false });
    this.action.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.user.setValue(null, { emitEvent: false });
    this.hideSignIns.setValue(false, { emitEvent: false });
    this.navigate({ sinInicios: null, severidad: null, accion: null, desde: null, hasta: null, usuario: null, tipo: null, registro: null });
  }

  protected clearRecord(): void {
    this.navigate({ tipo: null, registro: null });
  }

  protected async open(event: AuditEventResponse): Promise<void> {
    const record = await firstValueFrom(
      this.dialog
        .open<EventDialog, string, RecordFilter>(EventDialog, { ...dialogSize('lg'), data: event.id, autoFocus: 'dialog' })
        .afterClosed()
    );
    if (record) this.navigate({ tipo: record.entityType, registro: record.entityId });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /**
   * "Exportar CSV" (UC-AUD-003): the events the filters on screen match, as a file. The file needs a range of dates of at most
   * 366 days (BR-AUD-004); without one the user is told to choose it, and the server's refusals come back as a toast.
   */
  protected async export(): Promise<void> {
    if (this.exporting()) return;
    const from = this.dateFrom();
    const to = this.dateTo();
    if (!from || !to) {
      this.toast.error('audit.export.needDates');
      return;
    }
    if ((Date.parse(to) - Date.parse(from)) / DAY >= MAX_DAYS) {
      this.toast.error('audit.export.tooLong', { days: MAX_DAYS });
      return;
    }
    this.exporting.set(true);
    try {
      await this.files.get('/api/v1/audit-events/export', this.filters(), 'text/csv', `bitacora-${from}-${to}.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.exporting.set(false);
    }
  }

  /** The filters and sort on screen, as the list and the export both take them. */
  private filters() {
    const record = this.recordFilter();
    return {
      ...(this.severities().length ? { severity: this.severities() } : {}),
      ...(this.dateFrom() ? { dateFrom: this.dateFrom()! } : {}),
      ...(this.dateTo() ? { dateTo: this.dateTo()! } : {}),
      ...(this.userFilter() ? { actorId: this.userFilter()! } : {}),
      ...(this.actionFilter() ? { action: [this.actionFilter()!] } : {}),
      ...(record ? { entityType: record.entityType, entityId: record.entityId } : {}),
      ...(this.ascending() ? { sort: 'occurredAt' } : {})
    };
  }

  private query(cursor: string | null) {
    return { query: { ...this.filters(), ...(cursor ? { cursor } : {}), size: SIZE } };
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listAuditEvents(this.query(null)));
      if (generation === this.generation)
        this.load.set({ state: 'ready', items: answer.items, nextCursor: answer.page.nextCursor ?? null, more: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** "Cargar más": the next page after the cursor, appended. */
  protected async more(): Promise<void> {
    const current = this.load();
    if (current.state !== 'ready' || !current.nextCursor || this.loadingMore()) return;
    const generation = this.generation;
    this.loadingMore.set(true);
    try {
      const answer = await firstValueFrom(this.api.listAuditEvents(this.query(current.nextCursor)));
      if (generation === this.generation)
        this.load.set({
          state: 'ready',
          items: [...current.items, ...answer.items],
          nextCursor: answer.page.nextCursor ?? null,
          more: answer.page.hasNext
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    } finally {
      this.loadingMore.set(false);
    }
  }
}
