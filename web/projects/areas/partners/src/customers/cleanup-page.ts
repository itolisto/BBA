import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { CleanupCandidate, CleanupResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, IdempotencyKey, OriginNav, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CLEANUP_REASON_MAX, CLEANUP_REASON_MIN, cleanupRefusals } from './cleanup-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: readonly CleanupCandidate[] };

/** One page of the proposal at most; the proposal is read whole, page after page (UC-CLI-013 step 2). */
const PAGE_SIZE = 200;

/**
 * "Depuración de clientes" (UC-CLI-013, UC-CLI-014; BR-CLI-015): the ACTIVO customers still "Pendiente de clasificar", each with
 * what it owes (shown with `sale.read`) and whether it can be stopped; the chosen ones become INACTIVO with one reason, all or none.
 * A refusal marks its customers on the page (`CLI_CLEANUP_REFUSED`'s `customers`). Behind `customer.block`; V231's navy workspace.
 */
@Component({
  selector: 'bba-customer-cleanup-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    FieldComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    BannerComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.cleanup.title' | translate" [subtitle]="'partners.cleanup.subtitle' | translate" [back]="backTo" />
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.cleanup.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (refused().size > 0) {
          <bba-banner tone="danger" data-testid="cleanup-refused">
            {{ 'partners.cleanup.refused' | translate: { count: count(refused().size) } }}
          </bba-banner>
        }
        @if (items().length === 0) {
          <bba-empty-state icon="task_alt" [title]="'partners.cleanup.empty' | translate" data-testid="cleanup-empty" />
        } @else {
          <bba-card [heading]="'partners.cleanup.heading' | translate: { count: count(items().length) }">
            <bba-table data-testid="cleanup" [label]="'partners.cleanup.heading' | translate: { count: count(items().length) }">
              <thead>
                <tr>
                  <th scope="col" class="pick">
                    <bba-checkbox
                      data-testid="pick-all"
                      [labelHidden]="true"
                      [label]="'partners.cleanup.pickAll' | translate"
                      [checked]="allPicked()"
                      [indeterminate]="picked().size > 0 && !allPicked()"
                      [disabled]="pickable().length === 0"
                      (checkedChange)="toggleAll($event)"
                    />
                  </th>
                  <th scope="col">{{ 'partners.list.code' | translate }}</th>
                  <th scope="col">{{ 'partners.customers.list.customer' | translate }}</th>
                  <th scope="col">{{ 'partners.batches.document' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.cleanup.credit' | translate }}</th>
                  @if (showsBalance()) {
                    <th scope="col" class="num">{{ 'partners.cleanup.balance' | translate }}</th>
                  }
                  <th scope="col">{{ 'partners.cleanup.state' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (item of items(); track item.id) {
                  <tr data-testid="cleanup-row" [attr.data-code]="item.code">
                    <td class="pick">
                      <bba-checkbox
                        data-testid="pick"
                        [labelHidden]="true"
                        [label]="'partners.cleanup.pick' | translate: { name: item.legalName }"
                        [checked]="picked().has(item.id)"
                        [disabled]="!!item.holdReason || saving()"
                        (checkedChange)="toggle(item.id, $event)"
                      />
                    </td>
                    <td class="mono cell-nowrap">{{ item.code }}</td>
                    <th scope="row">
                      <a class="link name" [routerLink]="['/socios/clientes', item.id]" [state]="origin.from()">{{ item.legalName }}</a>
                    </th>
                    <td class="mono">{{ item.idKind }} {{ item.nit }}</td>
                    <td class="num">{{ item.creditEnabled ? money(item.creditLimit) : ('partners.cleanup.cash' | translate) }}</td>
                    @if (showsBalance()) {
                      <td class="num">{{ money(item.balance ?? 0) }}</td>
                    }
                    <td>
                      @if (refused().get(item.code); as reason) {
                        <bba-status-tag
                          data-testid="cleanup-row-refused"
                          tone="danger"
                          [label]="'partners.cleanup.reason.' + reason | translate"
                        />
                      } @else if (item.holdReason) {
                        <bba-status-tag
                          data-testid="cleanup-row-held"
                          tone="warning"
                          [label]="'partners.cleanup.reason.' + item.holdReason | translate"
                        />
                      } @else {
                        <span class="text-secondary">{{ 'partners.cleanup.free' | translate }}</span>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </bba-card>
          <bba-card>
            <div class="confirm">
              <bba-field
                data-testid="cleanup-reason"
                [label]="'partners.cleanup.reasonLabel' | translate"
                [control]="reason"
                [maxLength]="reasonMax"
                [hint]="'partners.cleanup.reasonHint' | translate: { min: reasonMin }"
              />
              <bba-reason data-testid="cleanup-reason-line" [text]="blockReason()" />
              <bba-button
                data-testid="cleanup-confirm"
                variant="filled"
                tone="warn"
                icon="person_off"
                [label]="'partners.cleanup.confirmButton' | translate: { count: count(picked().size) }"
                [loading]="saving()"
                [disabled]="!sendable()"
                (clicked)="confirmCleanup()"
              />
            </div>
          </bba-card>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .pick {
      width: var(--space-6);
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .confirm {
      display: grid;
      grid-template-columns: minmax(18rem, 1fr) auto auto;
      gap: var(--space-4);
      align-items: start;
    }
  `
})
export class CustomerCleanupPage {
  private readonly api = inject(CliApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page the cleanup was opened from, else the customer list. */
  protected readonly backTo = this.origin.back({
    url: '/socios/clientes',
    label: this.translate.instant('partners.customers.list.title') as string
  });
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  protected readonly reasonMin = CLEANUP_REASON_MIN;
  protected readonly reasonMax = CLEANUP_REASON_MAX;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly picked = signal<ReadonlySet<string>>(new Set());
  protected readonly saving = signal(false);
  /** UC-CLI-014 E3: the customers the last confirmation was refused for, by code. */
  protected readonly refused = signal<ReadonlyMap<string, string>>(new Map());
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.minLength(CLEANUP_REASON_MIN), Validators.maxLength(CLEANUP_REASON_MAX)]
  });
  private readonly reasonValue = signal('');
  private readonly key = new IdempotencyKey();

  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });
  protected readonly pickable = computed(() => this.items().filter((item) => !item.holdReason));
  protected readonly allPicked = computed(() => this.pickable().length > 0 && this.pickable().every((item) => this.picked().has(item.id)));
  /** The balances are shown only when the server sends them (`sale.read`). */
  protected readonly showsBalance = computed(() => this.items().some((item) => item.balance != null));
  /** UX-1: why the confirm button is disabled. */
  protected readonly blockReason = computed(() => {
    if (this.saving() || this.sendable()) return null;
    if (this.picked().size === 0) return 'partners.cleanup.blockedPick';
    return 'partners.cleanup.blockedReason';
  });
  protected readonly sendable = computed(() => {
    const reason = this.reasonValue().trim();
    return !this.saving() && this.picked().size > 0 && reason.length >= CLEANUP_REASON_MIN && reason.length <= CLEANUP_REASON_MAX;
  });

  constructor() {
    this.reason.valueChanges.subscribe((value) => {
      this.reasonValue.set(value);
      this.key.renew();
    });
    void this.reload();
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected toggle(id: string, on: boolean): void {
    const next = new Set(this.picked());
    if (on) next.add(id);
    else next.delete(id);
    this.picked.set(next);
    this.key.renew();
  }

  protected toggleAll(on: boolean): void {
    this.picked.set(on ? new Set(this.pickable().map((item) => item.id)) : new Set());
    this.key.renew();
  }

  /** UC-CLI-014: confirmed with the count; all or none. */
  protected async confirmCleanup(): Promise<void> {
    if (!this.sendable()) return;
    const ids = this.items()
      .filter((item) => this.picked().has(item.id))
      .map((item) => item.id);
    const reason = this.reason.value.trim();
    let answer: CleanupResponse | null = null;
    this.saving.set(true);
    try {
      const done = await firstValueFrom(
        this.confirm.confirm({
          title: 'partners.cleanup.confirm.title',
          message: 'partners.cleanup.confirm.message',
          warning: 'partners.cleanup.confirm.warning',
          params: { count: formatCount(ids.length) },
          tone: 'warn',
          confirmLabel: 'partners.cleanup.confirm.confirm',
          icon: 'person_off',
          action: async () => {
            try {
              answer = await firstValueFrom(
                this.api.confirmCustomerCleanup({ header: { 'Idempotency-Key': this.key.current() } }, { customerIds: ids, reason })
              );
            } catch (error) {
              this.refused.set(cleanupRefusals(toApiError(error)));
              throw error;
            }
          }
        })
      );
      if (!done || answer === null) return;
      const stopped: CleanupResponse = answer;
      this.toast.success('partners.cleanup.done', { count: formatCount(stopped.stopped) });
      this.refused.set(new Map());
      this.picked.set(new Set());
      this.reason.setValue('');
      this.key.renew();
      await this.reload();
    } finally {
      this.saving.set(false);
    }
  }

  protected async reload(): Promise<void> {
    try {
      const items: CleanupCandidate[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.api.getCustomerCleanupProposal({ query: { page, size: PAGE_SIZE } }));
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      const present = new Set(items.map((item) => item.id));
      this.picked.set(new Set([...this.picked()].filter((id) => present.has(id))));
      this.load.set({ state: 'ready', items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
