import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { CreditApprovalItem } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { APPROVAL_KINDS, APPROVAL_SORTS, DEFAULT_APPROVAL_SORT, kindOf, whyNot } from './approvals-rules';
import { type DecisionResult, LoanDecisions } from './loan-decisions';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CreditApprovalItem[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Autorizaciones de crédito" (UC-ASO-055): the credits waiting for a decision and the releases waiting for a signature, the oldest
 * first (`?tipo=&decidir=si&orden=&pagina=`). A row the caller may take (`mayDecide`) offers its actions; one the caller may not
 * keeps the reason in words (the engine's bar, a credit above their authority, a release with no seat to sign as), so a person is
 * never offered a decision they will be refused. The decision itself is the server's: this page asks for it and shows its refusals.
 */
@Component({
  selector: 'bba-approvals-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.approvals.title' | translate" [subtitle]="'association.approvals.subtitle' | translate" />

    @if (conflict()) {
      <bba-banner tone="warning" data-testid="approvals-conflict">{{ 'association.requests.page.conflict' | translate }}</bba-banner>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="filter"
        data-testid="kind-filter"
        [label]="'association.approvals.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'association.approvals.allKinds' | translate"
      />
      <bba-select
        class="filter"
        data-testid="decide-filter"
        [label]="'association.approvals.decide' | translate"
        [control]="decide"
        [options]="decideOptions"
        [emptyLabel]="'association.approvals.allRows' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.approvals.loading' | translate" />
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
              icon="inbox"
              data-testid="approvals-empty"
              [title]="'association.approvals.emptyTitle' | translate"
              [body]="'association.approvals.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="approvals"
            [label]="'association.approvals.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'association.approvals.fields.kind' | translate }}</th>
                <th bba-sort-header="folio" [label]="'association.requests.fields.folio' | translate"></th>
                <th scope="col">{{ 'association.requests.fields.member' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.requests.fields.product' | translate }}</th>
                <th bba-sort-header="amount" class="num" [label]="'association.requests.fields.amount' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'association.approvals.fields.stage' | translate }}</th>
                <th bba-sort-header="openedAt" class="hide-sm" [label]="'association.approvals.fields.openedAt' | translate"></th>
                <th scope="col">{{ 'association.approvals.fields.actions' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of $any(load()).items; track row.kind + row.loanId) {
                <tr [attr.data-folio]="row.folio" [attr.data-kind]="row.kind">
                  <td data-testid="approval-kind">{{ 'association.approvals.kinds.' + row.kind | translate }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a class="name" data-testid="approval-link" [routerLink]="['/asociacion/solicitudes', row.loanId]">{{ row.folio }}</a>
                  </th>
                  <td data-testid="approval-member">
                    {{ row.memberName }} <span class="text-secondary mono">{{ row.memberNumber }}</span>
                  </td>
                  <td class="hide-sm">{{ 'association.simulator.product.' + row.product | translate }}</td>
                  <td class="num cell-nowrap" data-testid="approval-amount">Q {{ money(row.amount) }}</td>
                  <td class="hide-sm" data-testid="approval-stage">{{ stage(row) }}</td>
                  <td class="hide-sm cell-nowrap" data-testid="approval-opened">{{ day(row.openedAt) }}</td>
                  <td>
                    @if (row.mayDecide) {
                      <div class="actions">
                        @if (row.kind === 'CREDIT') {
                          <bba-button
                            variant="filled"
                            icon="check"
                            data-testid="approve"
                            [label]="'association.approvals.approve.open' | translate"
                            (clicked)="approve(row)"
                          />
                        } @else {
                          <bba-button
                            variant="filled"
                            icon="how_to_reg"
                            data-testid="sign"
                            [label]="'association.approvals.sign.open' | translate"
                            (clicked)="sign(row)"
                          />
                        }
                        <bba-button
                          variant="outlined"
                          tone="warn"
                          icon="block"
                          data-testid="reject"
                          [label]="'association.approvals.reject' | translate"
                          (clicked)="reject(row)"
                        />
                      </div>
                    } @else {
                      <span class="text-secondary" data-testid="why" [attr.data-why]="why(row)">{{
                        'association.approvals.why.' + why(row) | translate
                      }}</span>
                    }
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
    .filter {
      flex: 0 0 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .name {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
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
  `
})
export class ApprovalsPage implements OnInit {
  readonly tipo = input<string | undefined>();
  readonly decidir = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly toast = inject(ToastService);
  private readonly decisions = inject(LoanDecisions);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly conflict = signal(false);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly decide = new FormControl<string | null>(null);
  protected readonly kindOptions: SelectOption[] = APPROVAL_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`association.approvals.kinds.${value}`) as string
  }));
  protected readonly decideOptions: SelectOption[] = [
    { value: 'si', label: this.translate.instant('association.approvals.mine') as string }
  ];
  private generation = 0;

  protected readonly sort = computed(() =>
    (APPROVAL_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_APPROVAL_SORT
  );
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly kindFilter = computed(() => kindOf(this.tipo()));
  protected readonly decideFilter = computed(() => this.decidir() === 'si');
  protected readonly filtered = computed(() => !!this.kindFilter() || this.decideFilter());

  constructor() {
    effect(() => {
      this.kindFilter();
      this.decideFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.decide.setValue(this.decideFilter() ? 'si' : null, { emitEvent: false });
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.decide.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ decidir: value, pagina: null }));
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected why(row: CreditApprovalItem): string {
    return whyNot(row) ?? '';
  }

  /** A credit shows who decides it (the route from the limit now); a release, the signature it waits for and who signed. */
  protected stage(row: CreditApprovalItem): string {
    if (row.kind === 'CREDIT') return row.route ? (this.translate.instant(`association.approvals.route.${row.route}`) as string) : '';
    const step = this.translate.instant(`association.approvals.step.${row.nextStep ?? 'VALIDATE'}`) as string;
    const signed = row.signedSeats.map((seat) => this.translate.instant(`association.requests.seat.${seat}`) as string);
    return signed.length > 0 ? `${step} · ${signed.join(', ')}` : step;
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_APPROVAL_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.kind.setValue(null, { emitEvent: false });
    this.decide.setValue(null, { emitEvent: false });
    this.navigate({ tipo: null, decidir: null, pagina: null });
  }

  protected async approve(row: CreditApprovalItem): Promise<void> {
    const result = await this.decisions.approve({
      loanId: row.loanId,
      version: row.version,
      folio: row.folio,
      memberName: row.memberName,
      amount: row.amount
    });
    await this.done(result, 'association.approvals.approve.done');
  }

  protected async sign(row: CreditApprovalItem): Promise<void> {
    const result = await this.decisions.sign({ loanId: row.loanId, version: row.version, folio: row.folio, seats: row.seats });
    await this.done(
      result,
      result && result !== 'conflict' && result.status === 'AUTORIZADO'
        ? 'association.approvals.sign.authorised'
        : 'association.approvals.sign.done'
    );
  }

  protected async reject(row: CreditApprovalItem): Promise<void> {
    const rejected =
      row.kind === 'CREDIT'
        ? await this.decisions.rejectCredit({ id: row.loanId, version: row.version, folio: row.folio })
        : await this.decisions.rejectRelease({ id: row.loanId, version: row.version, folio: row.folio });
    // A refusal stays in the dialog; whatever happened, the list shows the truth.
    if (rejected)
      this.toast.success(row.kind === 'CREDIT' ? 'association.approvals.rejectCredit.done' : 'association.approvals.rejectRelease.done');
    await this.reload();
  }

  private async done(result: DecisionResult, toastKey: string): Promise<void> {
    if (!result) return;
    this.conflict.set(result === 'conflict');
    if (result !== 'conflict') this.toast.success(toastKey);
    await this.reload();
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationCreditApprovals({
          query: {
            ...(this.kindFilter() ? { kind: this.kindFilter()! } : {}),
            ...(this.decideFilter() ? { mayDecide: true } : {}),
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
