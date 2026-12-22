import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { SupplierResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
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
import type { SupplierStatus } from './supplier-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierResponse[] };

const SIZE = 200;

/**
 * "Aprobación de proveedores" (UC-SUP-001 with a status filter; the prototype's tray L6834): two tabs, "Por revisar" and
 * "Por aprobar", each a route. A row opens the supplier's page, where the actions are (UC-SUP-005..007).
 */
@Component({
  selector: 'bba-approvals-page',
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
    <bba-page-header [title]="'partners.tray.title' | translate" [subtitle]="'partners.tray.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="local_shipping" [label]="'partners.tray.toList' | translate" (clicked)="toList()" />
      </div>
    </bba-page-header>
    <bba-tabs [label]="'partners.tray.tabs' | translate" [tabs]="tabs()">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'partners.list.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).items.length === 0) {
            <bba-empty-state
              icon="fact_check"
              [title]="'partners.tray.emptyTitle' | translate"
              [body]="'partners.tray.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="tray" [label]="'partners.tray.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'partners.list.code' | translate }}</th>
                  <th scope="col">{{ 'partners.list.supplier' | translate }}</th>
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
                @for (supplier of $any(load()).items; track supplier.id) {
                  <tr [attr.data-code]="supplier.code">
                    <td class="mono">{{ supplier.code }}</td>
                    <th scope="row">
                      <a
                        class="link name"
                        data-testid="supplier-link"
                        [routerLink]="['/socios/proveedores', supplier.id]"
                        [state]="origin.from()"
                        >{{ supplier.legalName }}</a
                      >
                      @if (supplier.barred; as bar) {
                        <bba-reason class="barred" data-testid="barred" [text]="'partners.barred.' + bar.role" />
                      }
                    </th>
                    <td class="mono">{{ supplier.nit }}</td>
                    <td class="mono secondary">{{ supplier.round.number }}</td>
                    <td class="secondary" data-testid="submitted-by">{{ supplier.round?.submittedBy?.name ?? '—' }}</td>
                    <td class="text-secondary secondary" data-testid="waiting-since">{{ waiting(supplier) }}</td>
                    <td class="text-secondary secondary">{{ updated(supplier) }}</td>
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
export class ApprovalsPage {
  /** The route's stage (`data.stage`). */
  readonly stage = input.required<SupplierStatus>();

  private readonly api = inject(SupApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  /** How many requests wait in each stage (PARTNERS-09), so the approver sees where the work is without opening each tab. */
  private readonly counts = signal<Partial<Record<SupplierStatus, number>>>({});
  protected readonly tabs = computed<TabLink[]>(() => [
    this.tab('review', 'PENDIENTE_VALIDACION', '/socios/proveedores/aprobaciones/por-revisar'),
    this.tab('approval', 'PENDIENTE_APROBACION', '/socios/proveedores/aprobaciones/por-aprobar')
  ]);
  private readonly stageValue = computed(() => this.stage());
  private generation = 0;

  constructor() {
    effect(() => {
      this.stageValue();
      untracked(() => void this.reload());
    });
  }

  private tab(id: string, stage: SupplierStatus, route: string): TabLink {
    const label = this.translate.instant(`partners.tray.${id}`) as string;
    const count = this.counts()[stage];
    return { id, label: count === undefined ? label : this.translate.instant('partners.tray.tabCount', { label, count }), route };
  }

  protected waiting(supplier: SupplierResponse): string {
    return supplier.waitingSince ? formatInstant(supplier.waitingSince) : '—';
  }

  protected updated(supplier: SupplierResponse): string {
    return formatInstant(supplier.updatedAt);
  }

  protected toList(): void {
    void this.router.navigate(['/socios/proveedores']);
  }

  /** One cheap request per stage, only for its `total`. A failure leaves the tab without a count. */
  private async loadCounts(): Promise<void> {
    for (const stage of ['PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION'] as const) {
      try {
        const answer = await firstValueFrom(this.api.listSuppliers({ query: { status: [stage], size: 1 } }));
        this.counts.update((counts) => ({ ...counts, [stage]: answer.page.total ?? undefined }));
      } catch {
        this.counts.update((counts) => ({ ...counts, [stage]: undefined }));
      }
    }
  }

  protected async reload(): Promise<void> {
    void this.loadCounts();
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      // Every page: a tray that showed only the first would hide the requests past it (`page.hasNext`).
      const items = await allPages((page) =>
        firstValueFrom(this.api.listSuppliers({ query: { status: [this.stage()], page, size: SIZE } }))
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
