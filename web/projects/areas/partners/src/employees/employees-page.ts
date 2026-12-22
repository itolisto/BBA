import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { EmployeeResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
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
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { EmployeeDialog, type EmployeeDialogData } from './employee-dialog';
import {
  BANK_STATE_TONE,
  EMPLOYEE_STATUSES,
  EMPLOYEE_STATUS_TONE,
  type EmployeeStatus,
  VERIFICATIONS,
  type Verification,
  bankState
} from './employee-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: EmployeeResponse[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['code', '-code', 'name', '-name'] as const;

/**
 * "Empleados" (UC-SUP-010, slice 14b stage 4): the company's employees as payees, with the state of their bank details' verification
 * (BR-SUP-023). Search by code, name, CUI or NIT, a status filter and the verification's; code order by default, sortable by name.
 * All in the URL (`?q=&estado=ACTIVO&verificacion=POR_VERIFICAR&orden=name&pagina=2`). "Nuevo empleado" for who may register one
 * (UC-SUP-012); a row opens the employee.
 */
@Component({
  selector: 'bba-employees-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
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
    <bba-page-header [title]="'partners.employees.list.title' | translate" [subtitle]="'partners.employees.list.subtitle' | translate">
      <div actions>
        @if (session.can('employee.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-employee"
            [label]="'partners.employees.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search
        class="search"
        [label]="'partners.employees.list.search' | translate"
        [value]="q() ?? ''"
        (valueChange)="search($event)"
      />
      <bba-select
        class="filter"
        data-testid="status-filter"
        [label]="'partners.employees.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'partners.employees.list.allStatuses' | translate"
      />
      <bba-select
        class="filter"
        data-testid="verification-filter"
        [label]="'partners.employees.list.verification' | translate"
        [control]="verification"
        [options]="verificationOptions"
        [emptyLabel]="'partners.employees.list.allVerifications' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.employees.list.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="badge"
              [title]="'partners.employees.list.emptyTitle' | translate"
              [body]="'partners.employees.list.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="employee-count">
            {{
              (filtered() ? 'partners.employees.list.countFiltered' : 'partners.employees.list.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="employees"
            [label]="'partners.employees.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="code" [label]="'partners.employees.fields.code' | translate"></th>
                <th bba-sort-header="name" [label]="'partners.employees.fields.name' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'partners.employees.fields.cui' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'partners.employees.fields.bankName' | translate }}</th>
                <th scope="col">{{ 'partners.employees.list.verification' | translate }}</th>
                <th scope="col">{{ 'partners.employees.list.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (employee of $any(load()).items; track employee.id) {
                <tr [attr.data-code]="employee.code">
                  <td class="mono cell-nowrap">{{ employee.code }}</td>
                  <th scope="row">
                    <a
                      class="link name"
                      data-testid="employee-link"
                      [routerLink]="['/socios/empleados', employee.id]"
                      [state]="origin.from()"
                      >{{ employee.name }}</a
                    >
                  </th>
                  <td class="mono hide-sm">{{ employee.cui }}</td>
                  <td class="hide-sm">{{ employee.bankName ?? '—' }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="employee-verification"
                      [tone]="bankTone(employee)"
                      [label]="'partners.employees.bank.' + bankOf(employee) | translate"
                    />
                  </td>
                  <td>
                    <bba-status-tag
                      data-testid="employee-status"
                      [tone]="statusTone(employee.status)"
                      [label]="'partners.employees.status.' + employee.status | translate"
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
    .name {
      font-weight: var(--font-weight-semibold);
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
export class EmployeesPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly verificacion = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SupApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = EMPLOYEE_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`partners.employees.status.${value}`) as string
  }));
  protected readonly verification = new FormControl<string | null>(null);
  protected readonly verificationOptions: SelectOption[] = VERIFICATIONS.map((value) => ({
    value,
    label: this.translate.instant(`partners.employees.list.verifications.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'code'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() => {
    const value = this.estado() ?? '';
    return (EMPLOYEE_STATUSES as readonly string[]).includes(value) ? (value as EmployeeStatus) : null;
  });
  protected readonly verificationFilter = computed(() => {
    const value = this.verificacion() ?? '';
    return (VERIFICATIONS as readonly string[]).includes(value) ? (value as Verification) : null;
  });
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter() || this.verificationFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.verificationFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.verification.setValue(this.verificationFilter(), { emitEvent: false });
    this.verification.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ verificacion: value, pagina: null }));
  }

  protected statusTone(status: EmployeeStatus) {
    return EMPLOYEE_STATUS_TONE[status];
  }

  protected bankOf(employee: EmployeeResponse) {
    return bankState(employee);
  }

  protected bankTone(employee: EmployeeResponse) {
    return BANK_STATE_TONE[bankState(employee)];
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'code' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.verification.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, verificacion: null, pagina: null });
  }

  /** UC-SUP-012: the new employee opens on its page. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<EmployeeDialog, EmployeeDialogData, EmployeeResponse>(EmployeeDialog, {
          ...dialogSize('md'),
          data: { employee: null },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('partners.employees.dialog.created');
    void this.origin.open(`/socios/empleados/${saved.id}`);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const verification = this.verificationFilter();
    try {
      const answer = await firstValueFrom(
        this.api.listEmployees({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(this.statusFilter() ? { status: [this.statusFilter()!] } : {}),
            ...(verification ? { bankVerified: verification === 'VERIFICADA' } : {}),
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
