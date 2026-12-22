import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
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
export function customerTrayTabs(translate: TranslateService, counts: CustomerTrayCounts = {}): TabLink[] {
  const withCount = (key: string, count: number | undefined): string => {
    const label = translate.instant(key) as string;
    return count === undefined ? label : (translate.instant('partners.tray.tabCount', { label, count }) as string);
  };
  return [
    { id: 'review', label: withCount('partners.tray.review', counts.review), route: '/socios/clientes/aprobaciones/por-revisar' },
    { id: 'approval', label: withCount('partners.tray.approval', counts.approval), route: '/socios/clientes/aprobaciones/por-aprobar' },
    { id: 'batches', label: translate.instant('partners.batches.tab') as string, route: '/socios/clientes/aprobaciones/lotes' }
  ];
}

/** How many requests wait in each stage (PARTNERS-09): the tabs say where the work is without opening each one. */
export interface CustomerTrayCounts {
  readonly review?: number;
  readonly approval?: number;
}

/** One cheap request per stage, only for its `total`; a failure leaves that tab without a count. */
export async function loadCustomerTrayCounts(api: CliApi): Promise<CustomerTrayCounts> {
  const total = async (stage: CustomerStatus): Promise<number | undefined> => {
    try {
      return (await firstValueFrom(api.listCustomers({ query: { status: [stage], size: 1 } }))).page.total ?? undefined;
    } catch {
      return undefined;
    }
  };
  const [review, approval] = await Promise.all([total('PENDIENTE_VALIDACION'), total('PENDIENTE_APROBACION')]);
  return { review, approval };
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
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    TabsComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.customers.tray.title' | translate" [subtitle]="'partners.customers.tray.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="badge" [label]="'partners.customers.tray.toList' | translate" (clicked)="toList()" />
      </div>
    </bba-page-header>
    <bba-tabs [label]="'partners.tray.tabs' | translate" [tabs]="tabs()">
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
                  <th scope="col" class="secondary">
                    {{ 'partners.tray.round' | translate
                    }}<bba-info-tip text="partners.tray.roundTip" [topic]="'partners.tray.round' | translate" />
                  </th>
                  <th scope="col" class="secondary">{{ 'partners.tray.submittedBy' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.tray.waitingSince' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.tray.updatedAt' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (customer of $any(load()).items; track customer.id) {
                  <tr [attr.data-code]="customer.code">
                    <td class="mono cell-nowrap">{{ customer.code }}</td>
                    <th scope="row">
                      <a
                        class="link name"
                        data-testid="customer-link"
                        [routerLink]="['/socios/clientes', customer.id]"
                        [state]="origin.from()"
                        >{{ customer.legalName }}</a
                      >
                      @if (customer.barred; as bar) {
                        <bba-reason class="barred" data-testid="barred" [text]="'partners.barred.' + bar.role" />
                      }
                    </th>
                    <td class="mono">{{ customer.nit }}</td>
                    <td class="mono secondary">{{ customer.round?.number ?? '—' }}</td>
                    <td class="secondary" data-testid="submitted-by">{{ customer.round?.submittedBy?.name ?? '—' }}</td>
                    <td class="text-secondary secondary" data-testid="waiting-since">{{ waiting(customer) }}</td>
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
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly counts = signal<CustomerTrayCounts>({});
  protected readonly tabs = computed<TabLink[]>(() => customerTrayTabs(this.translate, this.counts()));
  private readonly stageValue = computed(() => this.stage());
  private generation = 0;

  constructor() {
    effect(() => {
      this.stageValue();
      untracked(() => void this.reload());
    });
  }

  protected waiting(customer: CustomerResponse): string {
    return customer.waitingSince ? formatInstant(customer.waitingSince) : '—';
  }

  protected updated(customer: CustomerResponse): string {
    return formatInstant(customer.updatedAt);
  }

  protected toList(): void {
    void this.router.navigate(['/socios/clientes']);
  }

  protected async reload(): Promise<void> {
    void loadCustomerTrayCounts(this.api).then((counts) => this.counts.set(counts));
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
