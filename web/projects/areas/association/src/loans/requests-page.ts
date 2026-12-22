import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { AssociationLoanListItem } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatCount,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MemberPicker } from '../savings/member-picker';
import { LOAN_PRODUCTS } from './loan-rules';
import { DEFAULT_LOAN_SORT, LOAN_SORTS, LOAN_STATUSES, toneOfStatus } from './request-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: AssociationLoanListItem[]; hasNext: boolean; total: number };

const SIZE = 50;

/**
 * "Solicitudes y cobros" (UC-ASO-042): the association's loan requests, the newest folio first, filtered by member, status and
 * product (all in the URL: `?socio=&estado=&producto=&orden=-folio&pagina=2`). A row opens the loan (UC-ASO-043). "Nueva solicitud"
 * for who may create one (`association_loan.create`) goes to the simulator, where a quote is made from simulated terms (UC-ASO-040).
 */
@Component({
  selector: 'bba-requests-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    MemberPicker,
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
    <bba-page-header [title]="'association.requests.list.title' | translate" [subtitle]="'association.requests.list.subtitle' | translate">
      <div actions>
        @if (session.can('association_loan.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-request"
            [label]="'association.requests.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <div class="member" data-testid="member-filter">
        <bba-member-picker [label]="'association.requests.list.member' | translate" [control]="member" [preselected]="socio() ?? null" />
      </div>
      <bba-select
        class="filter"
        data-testid="status-filter"
        [label]="'association.requests.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'association.requests.list.allStatuses' | translate"
      />
      <bba-select
        class="filter"
        data-testid="product-filter"
        [label]="'association.requests.list.product' | translate"
        [control]="product"
        [options]="productOptions"
        [emptyLabel]="'association.requests.list.allProducts' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.requests.list.loading' | translate" />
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
              icon="request_quote"
              data-testid="requests-empty"
              [title]="'association.requests.list.emptyTitle' | translate"
              [body]="'association.requests.list.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="request-count">
            {{
              (filtered() ? 'association.requests.list.countFiltered' : 'association.requests.list.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="requests"
            [stickyFirstColumn]="true"
            [label]="'association.requests.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="folio" [label]="'association.requests.fields.folio' | translate"></th>
                <th bba-sort-header="memberName" [label]="'association.requests.fields.member' | translate"></th>
                <th bba-sort-header="product" class="hide-sm" [label]="'association.requests.fields.product' | translate"></th>
                <th bba-sort-header="amount" class="num" [label]="'association.requests.fields.amount' | translate"></th>
                <th bba-sort-header="disbursedOn" class="hide-sm" [label]="'association.requests.fields.disbursedOn' | translate"></th>
                <th bba-sort-header="status" [label]="'association.requests.fields.status' | translate"></th>
              </tr>
            </thead>
            <tbody>
              @for (loan of $any(load()).items; track loan.id) {
                <tr [attr.data-folio]="loan.folio">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="link"
                      data-testid="request-link"
                      [routerLink]="['/asociacion/solicitudes', loan.id]"
                      [state]="origin.from()"
                      >{{ loan.folio }}</a
                    >
                  </th>
                  <td data-testid="request-member">
                    <a
                      class="link"
                      data-testid="request-member-link"
                      [routerLink]="['/asociacion/socios', loan.memberId]"
                      [state]="origin.from()"
                      >{{ loan.memberName }}</a
                    >
                    <span class="text-secondary mono">{{ loan.memberNumber }}</span>
                  </td>
                  <td class="hide-sm" data-testid="request-product">{{ 'association.simulator.product.' + loan.product | translate }}</td>
                  <td class="num cell-nowrap" data-testid="request-amount">Q {{ money(loan.amount) }}</td>
                  <td class="hide-sm cell-nowrap" data-testid="request-disbursed">{{ day(loan.disbursedOn) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="request-status"
                      [tone]="tone(loan.status)"
                      [label]="'association.requests.status.' + loan.status | translate"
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
    .member {
      flex: 1 1 16rem;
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
    .count {
      margin: 0;
    }
  `
})
export class RequestsPage implements OnInit {
  readonly socio = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly producto = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly member = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly product = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = LOAN_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`association.requests.status.${value}`) as string
  }));
  protected readonly productOptions: SelectOption[] = LOAN_PRODUCTS.map((value) => ({
    value,
    label: this.translate.instant(`association.simulator.product.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() =>
    (LOAN_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_LOAN_SORT
  );
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() =>
    (LOAN_STATUSES as readonly string[]).includes(this.estado() ?? '') ? this.estado()! : null
  );
  protected readonly productFilter = computed(() =>
    (LOAN_PRODUCTS as readonly string[]).includes(this.producto() ?? '') ? this.producto()! : null
  );
  protected readonly filtered = computed(() => !!(this.socio() || this.statusFilter() || this.productFilter()));

  constructor() {
    effect(() => {
      this.socio();
      this.statusFilter();
      this.productFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.member.setValue(this.socio() ?? null, { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.product.setValue(this.productFilter(), { emitEvent: false });
    this.member.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ socio: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.product.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ producto: value, pagina: null }));
  }

  protected tone(status: string) {
    return toneOfStatus(status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_LOAN_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.member.setValue(null, { emitEvent: false });
    this.status.setValue(null, { emitEvent: false });
    this.product.setValue(null, { emitEvent: false });
    this.navigate({ socio: null, estado: null, producto: null, pagina: null });
  }

  /** A quote is made from simulated terms (UC-ASO-040): the simulator is where a new request starts. */
  protected create(): void {
    void this.router.navigate(['/asociacion/simulador'], { queryParams: { nueva: 'si', socio: this.socio() ?? null } });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationLoans({
          query: {
            ...(this.socio() ? { memberId: this.socio() } : {}),
            // The contract's enum lists the first stage's statuses only; the API takes every status of BR-ASO-015 (UC-ASO-042).
            ...(this.statusFilter() ? { status: [this.statusFilter()] as never } : {}),
            ...(this.productFilter() ? { product: [this.productFilter()] as never } : {}),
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
