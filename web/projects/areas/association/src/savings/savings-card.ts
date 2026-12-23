import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { LedgerRow, MemberResponse, SavingResponse, SavingsLedgerResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  KpiTileComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatAmount,
  formatDate
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { SAVING_STATUS_TONE, type VoidState, voidState } from './savings-rules';
import { confirmVoidSaving } from './void-saving';
import { YieldSimulation } from './yield-simulation';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; ledger: SavingsLedgerResponse };

/** How many of the latest records show before "Mostrar todos". */
const RECENT = 10;

/**
 * The member's "Ahorros" card (UC-ASO-022, UC-ASO-023, UC-ASO-025): the closing balances (ordinary, extraordinary, employer's and
 * the member's own), the ledger with the running balances after each record (the latest first), "Anular" for who holds
 * `association_saving.void`, the two ways in to record more ("Ahorro por planilla", "Otros aportes y retiros", this member
 * preselected) and the disclosure that simulates a year's yield. Read with `association_member.read`.
 */
@Component({
  selector: 'bba-savings-card',
  imports: [
    ButtonComponent,
    CardComponent,
    ErrorStateComponent,
    KpiTileComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    YieldSimulation,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card [heading]="'association.savings.card.title' | translate" data-testid="savings-card">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'association.savings.card.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" [compact]="true" (retry)="reload()" />
        }
        @default {
          @if (ledger(); as ledger) {
            <div class="tiles" data-testid="saving-balances">
              <bba-kpi-tile
                data-testid="balance-ordinary"
                [label]="'association.savings.balances.ordinary' | translate"
                [value]="money(ledger.balances.ordinary)"
              />
              <bba-kpi-tile
                data-testid="balance-extraordinary"
                [label]="'association.savings.balances.extraordinary' | translate"
                [value]="money(ledger.balances.extraordinary)"
              />
              <bba-kpi-tile
                data-testid="balance-employer"
                [label]="'association.savings.balances.employer' | translate"
                [value]="money(ledger.balances.employer)"
              />
              <bba-kpi-tile
                data-testid="balance-own"
                [label]="'association.savings.balances.own' | translate"
                [value]="money(ledger.balances.own)"
                [caption]="'association.savings.balances.ownNote' | translate"
              />
              <bba-kpi-tile
                data-testid="balance-total"
                [label]="'association.savings.balances.total' | translate"
                [value]="money(ledger.balances.total)"
                [caption]="'association.savings.balances.totalNote' | translate"
              />
            </div>
          }
          @if (session.can('association_saving.create')) {
            <div class="actions">
              <bba-button
                variant="outlined"
                icon="savings"
                data-testid="to-payroll"
                [label]="'association.savings.card.toPayroll' | translate"
                [disabled]="!active()"
                (clicked)="go('/asociacion/ahorro')"
              />
              <bba-button
                variant="outlined"
                icon="swap_horiz"
                data-testid="to-movements"
                [label]="'association.savings.card.toMovements' | translate"
                [disabled]="!active()"
                (clicked)="go('/asociacion/movimientos')"
              />
            </div>
            @if (!active()) {
              <p class="text-secondary note">{{ 'association.savings.card.needsActive' | translate }}</p>
            }
          }
          @if (rows().length === 0) {
            <p class="text-secondary note" data-testid="no-savings">{{ 'association.savings.card.empty' | translate }}</p>
          } @else {
            <bba-table data-testid="saving-ledger" [stickyFirstColumn]="true" [label]="'association.savings.card.ledger' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.savings.fields.number' | translate }}</th>
                  <th scope="col" class="cell-nowrap">{{ 'association.savings.fields.date' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.savings.fields.kind' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.savings.fields.ordinary' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.savings.fields.extraordinary' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.savings.fields.employer' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.savings.card.balanceAfter' | translate }}</th>
                  <th scope="col">{{ 'association.savings.fields.state' | translate }}</th>
                  <th scope="col" class="actions-col">
                    <span class="sr-only">{{ 'association.savings.fields.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of rows(); track row.saving.id) {
                  <tr [attr.data-number]="row.saving.number" [attr.data-status]="row.saving.status">
                    <td class="mono cell-nowrap">{{ row.saving.number }}</td>
                    <td class="cell-nowrap">{{ shown(row.saving.date) }}</td>
                    <td class="hide-sm">{{ 'association.savings.kind.' + row.saving.kind | translate }}</td>
                    <td class="num">{{ money(row.saving.ordinary) }}</td>
                    <td class="num hide-sm">{{ money(row.saving.extraordinary) }}</td>
                    <td class="num hide-sm">{{ money(row.saving.employer) }}</td>
                    <td class="num" data-testid="balance-after">
                      <span class="sr-only">{{ 'association.savings.card.balanceAfter' | translate }}</span>
                      {{ money(row.balance.own) }}
                    </td>
                    <td>
                      <bba-status-tag
                        data-testid="saving-status"
                        [tone]="statusTone(row.saving.status)"
                        [label]="'association.savings.status.' + row.saving.status | translate"
                      />
                      @if (row.saving.flagged) {
                        <bba-status-tag tone="warning" [label]="'association.savings.flagged' | translate" />
                      }
                    </td>
                    <td class="actions-col">
                      @if (session.can('association_saving.void')) {
                        @let barred = barredOf(row.saving);
                        @if (barred !== 'NONE') {
                          <bba-button
                            variant="text"
                            tone="warn"
                            icon="block"
                            data-testid="void-saving"
                            [label]="'association.savings.void.action' | translate"
                            [disabled]="barred !== 'OK'"
                            (clicked)="voidSaving(row.saving)"
                          />
                          @if (barred !== 'OK') {
                            <p class="text-secondary reason" data-testid="void-barred">
                              {{ 'association.savings.void.barred.' + barred | translate }}
                            </p>
                          }
                        }
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
            @if (hidden() > 0 || showAll()) {
              <div class="actions">
                <bba-button
                  variant="text"
                  data-testid="toggle-ledger"
                  [label]="
                    (showAll() ? 'association.savings.card.showRecent' : 'association.savings.card.showAll')
                      | translate: { count: all().length }
                  "
                  (clicked)="showAll.set(!showAll())"
                />
              </div>
            }
          }
          <bba-yield-simulation [memberId]="member().id" />
        }
      }
    </bba-card>
  `,
  styles: `
    @use 'breakpoints' as bp;
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 11rem), 1fr));
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin: var(--space-3) 0;
    }
    .note,
    .reason {
      margin: var(--space-2) 0;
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
export class SavingsCard {
  readonly member = input.required<MemberResponse>();

  private readonly api = inject(AsoApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  protected readonly session = inject(SessionStore);
  private readonly origin = inject(OriginNav);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly showAll = signal(false);
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly active = computed(() => this.member().status === 'ACTIVO');
  protected readonly ledger = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.ledger : null;
  });
  /** The ledger is oldest first (UC-ASO-022); the card shows the latest first. */
  protected readonly all = computed<LedgerRow[]>(() => [...(this.ledger()?.items ?? [])].reverse());
  protected readonly rows = computed(() => (this.showAll() ? this.all() : this.all().slice(0, RECENT)));
  protected readonly hidden = computed(() => Math.max(0, this.all().length - RECENT));

  constructor() {
    effect(() => {
      this.member().id;
      untracked(() => void this.reload());
    });
  }

  protected money(cents: number): string {
    return formatAmount(cents);
  }

  protected shown(iso: string): string {
    return formatDate(iso);
  }

  protected statusTone(status: string) {
    return SAVING_STATUS_TONE[status] ?? 'neutral';
  }

  protected barredOf(saving: SavingResponse): VoidState {
    return voidState(saving, this.me());
  }

  protected go(path: string): void {
    void this.origin.open(this.router.createUrlTree([path], { queryParams: { socio: this.member().id } }));
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({
        state: 'ready',
        ledger: await firstValueFrom(this.api.getAssociationMemberSavings({ path: { id: this.member().id } }))
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-025: the card reloads whatever the answer (a stale version too). */
  protected async voidSaving(saving: SavingResponse): Promise<void> {
    const done = await confirmVoidSaving(this.confirm, this.api, saving, this.member().name, () => this.reload());
    if (done) this.toast.success('association.savings.void.done');
    else await this.reload();
  }
}
