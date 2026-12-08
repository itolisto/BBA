import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { SupplierResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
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
import type { SupplierStatus } from './supplier-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierResponse[] };

const SIZE = 200;

/**
 * "Aprobación de proveedores" (UC-SUP-001 with a status filter; the prototype's tray L6834): two tabs, "Por revisar" and
 * "Por aprobar", each a route. A row opens the supplier's page, where the actions are (UC-SUP-005..007).
 */
@Component({
  selector: 'bba-approvals-page',
  // V231's navy workspace, tabs included (ADR-0024 stage 5c, the user's decision of 2026-12-08), as the suppliers' list and page.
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
    <bba-page-header [title]="'partners.tray.title' | translate" [subtitle]="'partners.tray.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="local_shipping" [label]="'partners.tray.toList' | translate" (clicked)="toList()" />
      </div>
    </bba-page-header>
    <bba-tabs [label]="'partners.tray.tabs' | translate" [tabs]="tabs">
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
                  <th scope="col" class="secondary">{{ 'partners.tray.round' | translate }}</th>
                  <th scope="col" class="secondary">{{ 'partners.tray.updatedAt' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (supplier of $any(load()).items; track supplier.id) {
                  <tr [attr.data-code]="supplier.code">
                    <td class="mono">{{ supplier.code }}</td>
                    <th scope="row">
                      <a class="name" data-testid="supplier-link" [routerLink]="['/socios/proveedores', supplier.id]">{{
                        supplier.legalName
                      }}</a>
                    </th>
                    <td class="mono">{{ supplier.nit }}</td>
                    <td class="mono secondary">{{ supplier.round.number }}</td>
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
export class ApprovalsPage {
  /** The route's stage (`data.stage`). */
  readonly stage = input.required<SupplierStatus>();

  private readonly api = inject(SupApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly tabs: TabLink[] = [
    {
      id: 'review',
      label: this.translate.instant('partners.tray.review') as string,
      route: '/socios/proveedores/aprobaciones/por-revisar'
    },
    {
      id: 'approval',
      label: this.translate.instant('partners.tray.approval') as string,
      route: '/socios/proveedores/aprobaciones/por-aprobar'
    }
  ];
  private readonly stageValue = computed(() => this.stage());
  private generation = 0;

  constructor() {
    effect(() => {
      this.stageValue();
      untracked(() => void this.reload());
    });
  }

  protected updated(supplier: SupplierResponse): string {
    return formatInstant(supplier.updatedAt);
  }

  protected toList(): void {
    void this.router.navigate(['/socios/proveedores']);
  }

  protected async reload(): Promise<void> {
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
