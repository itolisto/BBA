import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { CustomerBatchResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  TabsComponent,
  formatCount,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { allPages } from '../common/all-pages';
import { type CustomerTrayCounts, customerTrayTabs, loadCustomerTrayCounts } from './approvals-page';
import { BATCH_STATE_TONE, batchState } from './roster-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CustomerBatchResponse[] };

const SIZE = 200;

/**
 * The tab "Lotes" of "Aprobación de clientes" (UC-CLI-011): the roster batches, newest first, each with what waits at its
 * validation and its approval; a row opens the batch, where the bulk actions are (UC-CLI-016). "Cargar padrón" (UC-CLI-010) for
 * `customer.create`. V231's navy workspace, as the tray's other tabs.
 */
@Component({
  selector: 'bba-customer-batches-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    TabsComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.customers.tray.title' | translate" [subtitle]="'partners.customers.tray.subtitle' | translate">
      <div actions>
        @if (canLoad) {
          <bba-button
            data-testid="load-roster"
            variant="filled"
            icon="upload"
            [label]="'partners.batches.load' | translate"
            (clicked)="loadRoster()"
          />
        }
        <bba-button variant="text" icon="badge" [label]="'partners.customers.tray.toList' | translate" (clicked)="toList()" />
      </div>
    </bba-page-header>
    <bba-tabs [label]="'partners.tray.tabs' | translate" [tabs]="tabs()">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'partners.batches.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).items.length === 0) {
            <bba-empty-state
              icon="groups"
              [title]="'partners.batches.emptyTitle' | translate"
              [body]="'partners.batches.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="batches" [label]="'partners.batches.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'partners.batches.createdAt' | translate }}</th>
                  <th scope="col">{{ 'partners.batches.label' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.batches.createdBy' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.batches.rows' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.batches.atValidation' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.batches.atApproval' | translate }}</th>
                  <th scope="col" class="num secondary">{{ 'partners.batches.active' | translate }}</th>
                  <th scope="col">{{ 'partners.batches.state' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (batch of $any(load()).items; track batch.id) {
                  <tr data-testid="batch-row" [attr.data-label]="batch.sourceLabel">
                    <td class="cell-nowrap">{{ instant(batch.createdAt) }}</td>
                    <th scope="row">
                      <a
                        class="link name"
                        data-testid="batch-link"
                        [routerLink]="['/socios/clientes/lotes', batch.id]"
                        [state]="origin.from()"
                        >{{ batch.sourceLabel }}</a
                      >
                    </th>
                    <td class="text-secondary secondary">{{ batch.createdByName ?? '—' }}</td>
                    <td class="num">{{ count(batch.rowCount) }}</td>
                    <td class="num">{{ count(batch.atValidation) }}</td>
                    <td class="num">{{ count(batch.atApproval) }}</td>
                    <td class="num secondary">{{ count(batch.counts.active) }}</td>
                    <td>
                      <bba-status-tag [tone]="tone(batch)" [label]="'partners.batches.stateOf.' + state(batch) | translate" />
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
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .secondary {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class CustomerBatchesPage implements OnInit {
  private readonly api = inject(CliApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly canLoad = this.session.can('customer.create');
  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly counts = signal<CustomerTrayCounts>({});
  protected readonly tabs = computed(() => customerTrayTabs(this.translate, this.counts()));
  protected readonly state = batchState;

  ngOnInit(): void {
    void loadCustomerTrayCounts(this.api).then((counts) => this.counts.set(counts));
    void this.reload();
  }

  protected tone(batch: CustomerBatchResponse) {
    return BATCH_STATE_TONE[batchState(batch)];
  }

  protected instant(value: string): string {
    return formatInstant(value);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected toList(): void {
    void this.router.navigate(['/socios/clientes']);
  }

  protected loadRoster(): void {
    void this.router.navigate(['/socios/clientes/lotes/nuevo']);
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const items = await allPages((page) => firstValueFrom(this.api.listCustomerBatches({ query: { page, size: SIZE } })));
      this.load.set({ state: 'ready', items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
