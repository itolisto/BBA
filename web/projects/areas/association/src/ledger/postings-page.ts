import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AssociationPostingResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { CoaApi } from '@bba/api/coa';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  ReasonComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type TabLink,
  TabsComponent,
  ToastService,
  type ComboOption,
  dialogSize,
  formatAmount,
  formatDate,
  formatInstant,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { formatMonth } from '../members/member-rules';
import { PostDialog, type PostDialogData, type PostDialogResult } from './post-dialog';
import {
  POSTING_KINDS,
  POSTING_POST,
  POSTING_VOID,
  type PostingKind,
  type PostingView,
  kindOf,
  recentMonths,
  stateOf,
  viewOf,
  voidStateOf
} from './posting-rules';
import { confirmVoidPosting } from './void-posting';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: AssociationPostingResponse[]; hasNext: boolean };

const SIZE = 50;
const MONTHS_OFFERED = 24;
const ACCOUNT_PAGE = 200;

/**
 * "Integración contable" (UC-ASO-080..082, BR-ASO-029): the savings records, manual payments and applied lots that wait for their
 * entry ("Por contabilizar") and those posted ("Contabilizadas"), each with the lines it would post or posted. A holder of
 * `association_entry.post` opens the prepare form with "Contabilizar" (accounts only: the amounts are the record's); a holder of
 * `association_entry.void`, who is not the one who posted, undoes a posting with a reason and the movement returns to the queue. A
 * lot is one movement: its own payments are never offered. The tab, the kind, the month and the page are in the URL
 * (`?vista=&tipo=&mes=&pagina=`). Who may do what is the server's: the page only leaves out what the caller lacks the code for.
 */
@Component({
  selector: 'bba-postings-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    InfoTipComponent,
    PageHeaderComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TabsComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.ledger.title' | translate" [subtitle]="'association.ledger.subtitle' | translate" />

    <bba-tabs [label]="'association.ledger.views' | translate" [tabs]="tabs()">
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <bba-select
          class="filter"
          data-testid="kind-filter"
          [label]="'association.ledger.filters.kind' | translate"
          [control]="kindControl"
          [options]="kindOptions"
          [emptyLabel]="'association.ledger.filters.allKinds' | translate"
        />
        <bba-select
          class="filter"
          data-testid="month-filter"
          [label]="'association.ledger.filters.month' | translate"
          [control]="monthControl"
          [options]="monthOptions()"
          [emptyLabel]="'association.ledger.filters.allMonths' | translate"
        />
      </bba-filters-bar>

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'association.ledger.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="errorOf()!" (retry)="reload()" />
        }
        @default {
          @if (items().length === 0) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="library_books"
                data-testid="ledger-empty"
                [title]="'association.ledger.empty.' + view() + 'Title' | translate"
                [body]="'association.ledger.empty.' + view() + 'Body' | translate"
              />
            }
          } @else {
            @if (accountsFailed()) {
              <bba-banner tone="warning" data-testid="accounts-failed">{{
                'association.ledger.post.accountsFailed' | translate
              }}</bba-banner>
            }
            <bba-table
              data-testid="postings"
              [stickyFirstColumn]="true"
              [label]="'association.ledger.title' | translate"
              [paged]="true"
              [page]="page()"
              [hasNext]="hasNext()"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th scope="col">
                    {{ 'association.ledger.fields.number' | translate }}
                    <bba-info-tip text="association.ledger.referenceTip" [topic]="'association.ledger.fields.reference' | translate" />
                  </th>
                  <th scope="col">{{ 'association.ledger.fields.date' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.ledger.fields.kind' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.ledger.fields.member' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.ledger.fields.total' | translate }}</th>
                  <th scope="col">{{ 'association.ledger.fields.lines' | translate }}</th>
                  <th scope="col">{{ 'association.ledger.fields.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (movement of items(); track movement.kind + movement.id) {
                  <tr [attr.data-number]="movement.number" [attr.data-kind]="movement.kind" [attr.data-state]="movement.state">
                    <th scope="row" class="cell-nowrap">
                      <span class="mono">{{ movement.number }}</span>
                      <span class="text-secondary mono reference">{{ movement.reference }}</span>
                    </th>
                    <td class="cell-nowrap">{{ day(movement.date) }}</td>
                    <td class="hide-sm">
                      <bba-status-tag tone="neutral" [label]="'association.ledger.kinds.' + movement.kind | translate" />
                      @if (movement.loanNumber) {
                        <span class="text-secondary mono">{{ movement.loanNumber }}</span>
                      }
                    </td>
                    <td class="hide-sm">
                      @if (movement.memberName) {
                        {{ movement.memberName }} <span class="text-secondary mono">{{ movement.memberNumber }}</span>
                      } @else {
                        <span class="text-secondary">{{ 'association.ledger.noMember' | translate }}</span>
                      }
                    </td>
                    <td class="num cell-nowrap" data-testid="movement-total">{{ money(movement.total) }}</td>
                    <td>
                      <ul class="lines" data-testid="movement-lines">
                        @for (line of ordered(movement.lines); track $index) {
                          <li [attr.data-role]="line.role" [attr.data-side]="line.side">
                            <span class="side">{{ 'association.ledger.sides.' + line.side | translate }}</span>
                            @if (line.role) {
                              <span>{{ 'association.ledger.roles.' + line.role | translate }}</span>
                            }
                            @if (line.accountCode) {
                              <span class="mono" data-testid="line-account">{{ line.accountCode }}</span>
                              <span class="text-secondary">{{ line.accountName }}</span>
                            } @else {
                              <bba-status-tag
                                data-testid="line-missing"
                                tone="warning"
                                [label]="'association.ledger.missingAccount' | translate"
                              />
                            }
                            <span class="mono amount">{{ money(line.amount) }}</span>
                            @if (line.fixed) {
                              <span class="text-secondary">{{ 'association.ledger.fixed' | translate }}</span>
                            }
                          </li>
                        }
                      </ul>
                      @if (movement.entry; as entry) {
                        <p class="entry" data-testid="movement-entry">
                          {{ 'association.ledger.entry' | translate }}
                          @if (session.can('journal.read')) {
                            <a
                              class="link mono"
                              data-testid="entry-link"
                              [routerLink]="['/contabilidad/partidas', entry.id]"
                              [state]="origin.from()"
                              >{{ entry.number }}</a
                            >
                          } @else {
                            <span class="mono">{{ entry.number }}</span>
                          }
                          <span class="text-secondary">
                            {{ 'association.ledger.postedAt' | translate: { date: instant(movement.postedAt) } }}
                            @if (movement.postedBy && movement.postedBy === me()) {
                              {{ 'association.ledger.byYou' | translate }}
                            }
                          </span>
                        </p>
                      }
                    </td>
                    <td>
                      @if (movement.state === 'UNPOSTED') {
                        @if (session.can(postCode)) {
                          @let missing = missingOf(movement);
                          <bba-button
                            variant="filled"
                            icon="check"
                            data-testid="post"
                            [label]="(missing > 0 ? 'association.ledger.post.openMissing' : 'association.ledger.post.open') | translate"
                            [loading]="busy() === movement.id"
                            (clicked)="post(movement)"
                          />
                          @if (missing > 0) {
                            <bba-reason data-testid="post-missing" text="association.ledger.post.missing" [params]="{ count: missing }" />
                          }
                        }
                      } @else if (session.can(voidCode)) {
                        @let barred = barredOf(movement);
                        <bba-button
                          variant="outlined"
                          icon="undo"
                          data-testid="void"
                          [label]="'association.ledger.void.open' | translate"
                          [disabled]="barred !== 'OK'"
                          (clicked)="voidPosting(movement)"
                        />
                        @if (barred === 'AUTHOR') {
                          <bba-reason data-testid="void-barred" text="association.ledger.void.barred" />
                        }
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .lines {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .lines li {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: var(--space-2);
    }
    .side {
      font-weight: var(--font-weight-semibold);
    }
    .amount {
      margin-inline-start: auto;
    }
    .reference {
      display: block;
    }
    .entry {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin: var(--space-2) 0 0;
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
export class PostingsPage {
  readonly vista = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly chart = inject(CoaApi);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly postCode = POSTING_POST;
  protected readonly voidCode = POSTING_VOID;

  protected readonly load = signal<Load>({ state: 'loading' });

  /** The lines in the books' order: Debe first, then Haber (ASO-16). */
  protected ordered(lines: AssociationPostingResponse['lines']): AssociationPostingResponse['lines'] {
    return [...lines].sort((a, b) => Number(a.side === 'CREDIT') - Number(b.side === 'CREDIT'));
  }

  /** How many lines still have no account: "Contabilizar" opens the form to choose them (ASO-16). */
  protected missingOf(movement: AssociationPostingResponse): number {
    return movement.lines.filter((line) => !line.accountCode).length;
  }
  protected readonly busy = signal<string | null>(null);
  private readonly postLock = new ActionLock();
  protected readonly accountsFailed = signal(false);
  private accounts: ComboOption[] | null = null;
  private generation = 0;

  protected readonly kindControl = new FormControl<string | null>(null);
  protected readonly monthControl = new FormControl<string | null>(null);
  protected readonly kindOptions: SelectOption[] = POSTING_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`association.ledger.kinds.${value}`) as string
  }));
  protected readonly monthOptions = computed<SelectOption[]>(() => {
    const months = recentMonths(todayInGuatemala().slice(0, 7), MONTHS_OFFERED);
    const asked = this.month();
    return (asked && !months.includes(asked) ? [asked, ...months] : months).map((value) => ({ value, label: formatMonth(value) }));
  });

  protected readonly view = computed<PostingView>(() => viewOf(this.vista()));
  protected readonly kind = computed<PostingKind | null>(() => kindOf(this.tipo()));
  protected readonly month = computed(() => (/^\d{4}-(0[1-9]|1[0-2])$/.test(this.mes() ?? '') ? this.mes()! : null));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly filtered = computed(() => !!(this.kind() || this.month()));
  protected readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });
  protected readonly hasNext = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.hasNext;
  });
  protected readonly errorOf = computed(() => {
    const load = this.load();
    return load.state === 'error' ? load.error : null;
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const view = this.view();
    return (['pendientes', 'contabilizadas'] as const).map((id) => ({
      id,
      label: this.translate.instant(`association.ledger.tabs.${id}`) as string,
      route: '/asociacion/integracion-contable',
      queryParams: { vista: id === 'pendientes' ? null : id, pagina: null },
      active: view === id
    }));
  });

  constructor() {
    effect(() => {
      this.view();
      this.kind();
      this.month();
      this.page();
      untracked(() => void this.reload());
    });
    effect(() => {
      const kind = this.kind();
      const month = this.month();
      untracked(() => {
        if (this.kindControl.value !== kind) this.kindControl.setValue(kind, { emitEvent: false });
        if (this.monthControl.value !== month) this.monthControl.setValue(month, { emitEvent: false });
      });
    });
    this.kindControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.navigate({ tipo: value || null, pagina: null }));
    this.monthControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.navigate({ mes: value || null, pagina: null }));
  }

  protected money(cents: number): string {
    return formatAmount(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }
  protected barredOf(movement: AssociationPostingResponse) {
    return voidStateOf(movement, this.me());
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page > 1 ? String(page) : null });
  }
  protected clearFilters(): void {
    this.navigate({ tipo: null, mes: null, pagina: null });
  }
  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationPostings({
          query: {
            state: stateOf(this.view()),
            ...(this.kind() ? { kind: this.kind()! } : {}),
            ...(this.month() ? { month: this.month()! } : {}),
            ...(this.view() === 'contabilizadas' ? { sort: '-postedAt' } : {}),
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

  /** The chart's active posting accounts, read once for the pickers (a chart that cannot be read leaves them empty, with a notice). */
  private async accountChoices(): Promise<ComboOption[]> {
    if (this.accounts) return this.accounts;
    const options: ComboOption[] = [];
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.chart.listAccounts({ query: { page, size: ACCOUNT_PAGE, sort: 'code' } }));
        for (const account of answer.items) {
          if (account.role === 'POSTING' && account.status === 'ACTIVE')
            options.push({ value: account.id, code: account.code, label: account.name });
        }
        if (!answer.page.hasNext) break;
      }
      this.accountsFailed.set(false);
      this.accounts = options;
    } catch {
      this.accountsFailed.set(true);
    }
    return options;
  }

  /** The prepare form of one movement: the lines as the queue showed them, the accounts to choose. */
  protected async post(movement: AssociationPostingResponse): Promise<void> {
    // From the press, over the accounts' read and the dialog, until the queue is read again: a second press opens nothing.
    await this.postLock.run(async () => {
      this.busy.set(movement.id);
      const accounts = await this.accountChoices();
      this.busy.set(null);
      const data: PostDialogData = { movement, accounts, accountsFailed: this.accountsFailed() };
      const result = await firstValueFrom(
        this.dialog
          // The dialog itself takes the focus: a focused account picker opens its list over the other picker and the Save button.
          .open<PostDialog, PostDialogData, PostDialogResult>(PostDialog, { ...dialogSize('md'), autoFocus: 'dialog', data })
          .afterClosed()
      );
      if (result === 'posted') this.toast.success('association.ledger.post.done', { number: movement.number });
      if (result) await this.reload();
    });
  }

  protected async voidPosting(movement: AssociationPostingResponse): Promise<void> {
    const done = await confirmVoidPosting(this.confirm, this.api, movement, () => this.reload());
    if (done) this.toast.success('association.ledger.void.done', { number: movement.number });
    else await this.reload();
  }
}
