import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  type TabLink,
  TableComponent,
  TabsComponent,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { allPages } from '../common/all-pages';
import type { CustomerStatus } from './customer-rules';

/**
 * The tray's tabs: "Por revisar", "Por aprobar" and, since T-AR stage 3, "Lotes" (UC-CLI-011), the roster batches; shared with
 * the batches' page.
 */
export function customerTrayTabs(translate: TranslateService): TabLink[] {
  return [
    { id: 'review', label: translate.instant('partners.tray.review') as string, route: '/socios/clientes/aprobaciones/por-revisar' },
    { id: 'approval', label: translate.instant('partners.tray.approval') as string, route: '/socios/clientes/aprobaciones/por-aprobar' },
    { id: 'batches', label: translate.instant('partners.batches.tab') as string, route: '/socios/clientes/aprobaciones/lotes' }
  ];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CustomerResponse[] };

const SIZE = 200;

/**
 * "Aprobación de clientes" (UC-CLI-001 with a status filter; the prototype's tray L6996), as the suppliers': two tabs, "Por revisar"
 * and "Por aprobar", each a route. A row opens the customer's page, where the actions are (UC-CLI-005..007).
 */
@Component({
  selector: 'bba-customer-approvals-page',
  // V231's navy workspace (ADR-0024, 1i): the Cuentas por cobrar workspace, as the suppliers'.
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.customers.tray.title' | translate" [subtitle]="'partners.customers.tray.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="badge" [label]="'partners.customers.tray.toList' | translate" (clicked)="toList()" />
      </div>
    </bba-page-header>
    <bba-tabs [label]="'partners.tray.tabs' | translate" [tabs]="tabs">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'partners.customers.list.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).items.length === 0) {
            <bba-empty-state
              icon="fact_check"
              [title]="'partners.tray.emptyTitle' | translate"
              [body]="'partners.customers.tray.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="tray" [label]="'partners.customers.tray.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'partners.list.code' | translate }}</th>
                  <th scope="col">{{ 'partners.customers.list.customer' | translate }}</th>
                  <th scope="col">{{ 'partners.list.nit' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.tray.round' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.tray.updatedAt' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (customer of $any(load()).items; track customer.id) {
                  <tr [attr.data-code]="customer.code">
                    <td class="mono cell-nowrap">{{ customer.code }}</td>
                    <th scope="row">
                      <a class="name" data-testid="customer-link" [routerLink]="['/socios/clientes', customer.id]">{{
                        customer.legalName
                      }}</a>
                    </th>
                    <td class="mono">{{ customer.nit }}</td>
                    <td class="mono secondary">{{ customer.round?.number ?? '—' }}</td>
                    <td class="text-secondary secondary">{{ updated(customer) }}</td>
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
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .secondary {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class CustomerApprovalsPage {
  /** The route's stage (`data.stage`). */
  readonly stage = input.required<CustomerStatus>();

  private readonly api = inject(CliApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly tabs: TabLink[] = customerTrayTabs(this.translate);
  private readonly stageValue = computed(() => this.stage());
  private generation = 0;

  constructor() {
    effect(() => {
      this.stageValue();
      untracked(() => void this.reload());
    });
  }

  protected updated(customer: CustomerResponse): string {
    return formatInstant(customer.updatedAt);
  }

  protected toList(): void {
    void this.router.navigate(['/socios/clientes']);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      // Every page: a tray that showed only the first would hide the requests past it (`page.hasNext`).
      const items = await allPages((page) =>
        firstValueFrom(this.api.listCustomers({ query: { status: [this.stage()], page, size: SIZE } }))
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
