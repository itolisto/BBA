import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { LabourFileItem, LabourFileResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FILE_STATUSES, FILE_STATUS_TONE, FREQUENCIES, type FileStatus, type Frequency, SCHEMES, type Scheme } from '../payroll-rules';
import { FileDialog, type FileDialogData } from './file-dialog';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: LabourFileItem[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['employeeCode', '-employeeCode', 'hireDate', '-hireDate'] as const;

/**
 * "Expedientes" (UC-PRL-004, slice 20a; V231's `btPeoplePanel`): the company's labour files with the employee, the scheme and
 * frequency, the position, the hire date, the salary in force today and the status. Search by the file's code or the employee's name
 * or `EMP-` code, filters by status and scheme; code order by default, sortable by hire date. All in the URL
 * (`?q=&estado=ACTIVO&esquema=TURNOS&orden=hireDate&pagina=2`). "Cargar expediente existente" (UC-PRL-003) for who holds `payroll.employee`; "Registrar alta" goes to Altas (UX-37).
 */
@Component({
  selector: 'bba-labour-files-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.list.title' | translate" [subtitle]="'payroll.list.subtitle' | translate">
      <div actions>
        @if (session.can('payroll.employee')) {
          <bba-button
            variant="filled"
            icon="person_add"
            data-testid="new-hire"
            [label]="'payroll.list.newHire' | translate"
            (clicked)="registerHire()"
          />
          <bba-button variant="outlined" icon="add" data-testid="open-file" [label]="'payroll.list.new' | translate" (clicked)="open()" />
          <bba-info-tip text="payroll.list.newHint" [topic]="'payroll.list.new' | translate" />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'payroll.list.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="filter"
        data-testid="status-filter"
        [label]="'payroll.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'payroll.list.allStatuses' | translate"
      />
      <bba-select
        class="filter"
        data-testid="scheme-filter"
        [label]="'payroll.list.scheme' | translate"
        [control]="scheme"
        [options]="schemeOptions"
        [emptyLabel]="'payroll.list.allSchemes' | translate"
      />
      <bba-select
        class="filter"
        data-testid="frequency-filter"
        [label]="'payroll.list.frequency' | translate"
        [control]="frequency"
        [options]="frequencyOptions"
        [emptyLabel]="'payroll.list.allFrequencies' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.list.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state icon="badge" [title]="'payroll.list.emptyTitle' | translate" [body]="'payroll.list.emptyBody' | translate" />
          }
        } @else {
          <p class="text-secondary count" data-testid="file-count">
            {{ (filtered() ? 'payroll.list.countFiltered' : 'payroll.list.count') | translate: { count: formatCount($any(load()).total) } }}
          </p>
          <bba-table
            data-testid="labour-files"
            [label]="'payroll.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="employeeCode" [label]="'payroll.fields.employeeCode' | translate"></th>
                <th scope="col">{{ 'payroll.fields.employee' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.fields.position' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.fields.scheme' | translate }}</th>
                <th bba-sort-header="hireDate" [label]="'payroll.fields.hireDate' | translate"></th>
                <th scope="col" class="num">{{ 'payroll.fields.salaryInForce' | translate }}</th>
                <th scope="col">{{ 'payroll.fields.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (file of $any(load()).items; track file.id) {
                <tr [attr.data-code]="file.employeeCode">
                  <td class="mono cell-nowrap">
                    <a class="link code" data-testid="file-link" [routerLink]="['/nomina/expedientes', file.id]" [state]="origin.from()">{{
                      file.employeeCode
                    }}</a>
                  </td>
                  <th scope="row">
                    <span class="name">{{ file.employee.name }}</span>
                    <span class="text-secondary mono partner">{{ file.employee.code }}</span>
                  </th>
                  <td class="hide-sm">{{ file.position }}</td>
                  <td class="hide-sm">
                    {{ 'payroll.scheme.' + file.scheme | translate }} · {{ 'payroll.frequency.' + file.frequency | translate }}
                  </td>
                  <td class="cell-nowrap">{{ date(file.hireDate) }}</td>
                  <td class="num" data-testid="file-salary">{{ money(file.salaryInForce) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="file-status"
                      [tone]="tone(file.status)"
                      [label]="'payroll.status.' + file.status | translate"
                    />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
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
    .search {
      flex: 1 1 16rem;
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .code,
    .name {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .partner {
      display: block;
      font-weight: var(--font-weight-regular);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .count {
      margin: 0;
    }
  `
})
export class FilesPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly esquema = input<string | undefined>();
  readonly frecuencia = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = FILE_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.status.${value}`) as string
  }));
  protected readonly scheme = new FormControl<string | null>(null);
  protected readonly schemeOptions: SelectOption[] = SCHEMES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.scheme.${value}`) as string
  }));
  protected readonly frequency = new FormControl<string | null>(null);
  protected readonly frequencyOptions: SelectOption[] = FREQUENCIES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.frequency.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'employeeCode'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() =>
    (FILE_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as FileStatus) : null
  );
  protected readonly schemeFilter = computed(() =>
    (SCHEMES as readonly string[]).includes(this.esquema() ?? '') ? (this.esquema() as Scheme) : null
  );
  protected readonly frequencyFilter = computed(() =>
    (FREQUENCIES as readonly string[]).includes(this.frecuencia() ?? '') ? (this.frecuencia() as Frequency) : null
  );
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter() || this.schemeFilter() || this.frequencyFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.schemeFilter();
      this.frequencyFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.scheme.setValue(this.schemeFilter(), { emitEvent: false });
    this.scheme.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ esquema: value, pagina: null }));
    this.frequency.setValue(this.frequencyFilter(), { emitEvent: false });
    this.frequency.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ frecuencia: value, pagina: null }));
  }

  /** A file's status tag; an unknown status is neutral. */
  protected tone(status: string) {
    return FILE_STATUS_TONE[status as FileStatus] ?? 'neutral';
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'employeeCode' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.scheme.setValue(null, { emitEvent: false });
    this.frequency.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, esquema: null, frecuencia: null, pagina: null });
  }

  /** A new person is registered in Altas (UX-37): their file opens when the hire is authorised. */
  protected registerHire(): void {
    void this.origin.open('/nomina/personal/altas');
  }

  /** UC-PRL-003 (UX-54, "Cargar expediente existente"): the file of an employee who already works there; it opens on its page. */
  protected async open(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<FileDialog, FileDialogData, LabourFileResponse>(FileDialog, {
          ...dialogSize('lg'),
          data: { file: null },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('payroll.page.done.saved');
    void this.router.navigate(['/nomina/expedientes', saved.id]);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listLabourFiles({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(this.statusFilter() ? { status: [this.statusFilter()!] } : {}),
            ...(this.schemeFilter() ? { scheme: [this.schemeFilter()!] } : {}),
            ...(this.frequencyFilter() ? { frequency: [this.frequencyFilter()!] } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation)
        this.load.set({
          state: 'ready',
          items: answer.items,
          hasNext: answer.page.hasNext,
          total: answer.page.total ?? answer.items.length
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
