import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { MemberResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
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
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MemberDialog, type MemberDialogData } from './member-dialog';
import { MEMBER_SORTS, MEMBER_STATUSES, MEMBER_STATUS_TONE, type MemberStatus, bankState, BANK_STATE_TONE } from './member-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: MemberResponse[]; hasNext: boolean; total: number };

const SIZE = 50;

/**
 * "Maestro de socios" (UC-ASO-003): the association's members, with the state of their bank details and of their payroll
 * instruction. Search by name, employer code, legacy code or number, a status filter and a sort, all in the URL
 * (`?q=&estado=ACTIVO&orden=-number&pagina=2`). "Nuevo asociado" for who may register one (UC-ASO-005); a row opens the member.
 */
@Component({
  selector: 'bba-members-page',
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
    <bba-page-header [title]="'association.members.list.title' | translate" [subtitle]="'association.members.list.subtitle' | translate">
      <div actions>
        @if (session.can('association_member.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-member"
            [label]="'association.members.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search
        class="search"
        [label]="'association.members.list.search' | translate"
        [value]="q() ?? ''"
        (valueChange)="search($event)"
      />
      <bba-select
        class="filter"
        data-testid="status-filter"
        [label]="'association.members.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'association.members.list.allStatuses' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.members.list.loading' | translate" />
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
              icon="diversity_3"
              [title]="'association.members.list.emptyTitle' | translate"
              [body]="'association.members.list.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="member-count">
            {{
              (filtered() ? 'association.members.list.countFiltered' : 'association.members.list.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="members"
            [stickyFirstColumn]="true"
            [label]="'association.members.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'association.members.fields.number' | translate"></th>
                <th bba-sort-header="name" [label]="'association.members.fields.name' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'association.members.fields.employerCode' | translate }}</th>
                <th scope="col" class="hide-sm">
                  {{ 'association.members.list.bank' | translate }}
                  <bba-info-tip text="association.members.list.bankTip" [topic]="'association.members.list.bank' | translate" />
                </th>
                <th scope="col" class="hide-sm">
                  {{ 'association.members.list.instruction' | translate }}
                  <bba-info-tip
                    text="association.members.list.instructionTip"
                    [topic]="'association.members.list.instruction' | translate"
                  />
                </th>
                <th scope="col">
                  {{ 'association.members.list.status' | translate }}
                  <bba-info-tip text="association.members.list.statusTip" [topic]="'association.members.list.status' | translate" />
                </th>
                <th scope="col">{{ 'association.members.list.actions' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (member of $any(load()).items; track member.id) {
                <tr [attr.data-number]="member.number">
                  <td class="mono cell-nowrap">{{ member.number }}</td>
                  <th scope="row">
                    <a class="link" data-testid="member-link" [routerLink]="['/asociacion/socios', member.id]" [state]="origin.from()">{{
                      member.name
                    }}</a>
                  </th>
                  <td class="mono hide-sm">{{ member.employerCode }}</td>
                  <td class="hide-sm">
                    <bba-status-tag
                      data-testid="member-bank"
                      [tone]="bankTone(member)"
                      [label]="'association.members.bankState.' + bankOf(member) | translate"
                    />
                  </td>
                  <td class="hide-sm">
                    @if (member.instruction; as instruction) {
                      <bba-status-tag
                        data-testid="member-instruction"
                        [tone]="instructionTone(instruction.state)"
                        [label]="'association.instruction.state.' + instruction.state | translate"
                      />
                    } @else {
                      <span class="text-secondary">{{ 'association.members.list.noInstruction' | translate }}</span>
                    }
                  </td>
                  <td>
                    <bba-status-tag
                      data-testid="member-status"
                      [tone]="statusTone(member.status)"
                      [label]="'association.members.status.' + member.status | translate"
                    />
                  </td>
                  <td>
                    <bba-button
                      variant="text"
                      size="sm"
                      icon="receipt_long"
                      data-testid="member-statement"
                      [ariaLabel]="'association.members.list.statementLink' | translate: { name: member.name }"
                      (clicked)="openStatement(member)"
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
export class MembersPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = MEMBER_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`association.members.status.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() => ((MEMBER_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'name'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() => {
    const value = this.estado() ?? '';
    return (MEMBER_STATUSES as readonly string[]).includes(value) ? (value as MemberStatus) : null;
  });
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
  }

  protected statusTone(status: string) {
    return MEMBER_STATUS_TONE[status as MemberStatus] ?? 'neutral';
  }

  protected bankOf(member: MemberResponse) {
    return bankState(member.bank);
  }

  protected bankTone(member: MemberResponse) {
    return BANK_STATE_TONE[bankState(member.bank)];
  }

  protected instructionTone(state: string) {
    return state === 'HABILITADA' ? 'success' : state === 'PENDIENTE' ? 'warning' : 'neutral';
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'name' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, pagina: null });
  }

  protected openStatement(member: MemberResponse): void {
    void this.origin.open(`/asociacion/estado-de-cuenta/${member.id}`);
  }

  /** UC-ASO-005: the new member opens on its page. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<MemberDialog, MemberDialogData, MemberResponse>(MemberDialog, {
          ...dialogSize('md'),
          data: { member: null },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('association.members.dialog.created');
    void this.origin.open(`/asociacion/socios/${saved.id}`);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationMembers({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(this.statusFilter() ? { status: [this.statusFilter()!] } : {}),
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
