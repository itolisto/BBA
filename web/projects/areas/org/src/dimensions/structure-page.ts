import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import type { DimensionValueResponse } from '@bba/api';
import { RouterLink } from '@angular/router';
import { DimApi } from '@bba/api/dim';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import { CardComponent, ErrorStateComponent, SpinnerComponent, StatusTagComponent, TableComponent, formatCount } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import type { DimensionKind } from './kinds';
import { loadAll } from './value-actions';

interface Overview {
  readonly counts: readonly { readonly kind: DimensionKind; readonly key: string; readonly active: number; readonly total: number }[];
  readonly departments: number;
  readonly regions: readonly { readonly region: DimensionValueResponse; readonly branches: readonly DimensionValueResponse[] }[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; overview: Overview };

const ORDER: readonly { kind: DimensionKind; key: string }[] = [
  { kind: 'regions', key: 'region' },
  { kind: 'branches', key: 'branch' },
  { kind: 'cost-centers', key: 'costCenter' },
  { kind: 'business-lines', key: 'businessLine' },
  { kind: 'projects', key: 'project' }
];

/**
 * "Estructura" (UC-DIM-001, the prototype's "Estructura Organizacional"): read only. One tile per kind with its active values and
 * the total, the departments that have a branch, and each region with its branches and their departments (BR-ORG-001).
 */
@Component({
  selector: 'bba-structure-page',
  imports: [RouterLink, CardComponent, TableComponent, StatusTagComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'org.dim.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <p class="text-secondary note">{{ 'org.dim.structure.readOnly' | translate }}</p>
        <ul class="tiles" data-testid="structure-tiles">
          @for (count of overview()!.counts; track count.kind) {
            <li class="tile" [attr.data-kind]="count.kind">
              <span class="text-overline">{{ 'org.dim.kinds.' + count.key + '.plural' | translate }}</span>
              <span class="figure mono">{{ formatCount(count.active) }}</span>
              <span class="text-caption">{{ inactiveNote(count.total - count.active) }}</span>
            </li>
          }
          <li class="tile" data-kind="departments">
            <span class="text-overline">{{ 'org.dim.structure.departments' | translate }}</span>
            <span class="figure mono">{{ formatCount(overview()!.departments) }}</span>
            <span class="text-caption">{{ 'org.dim.structure.departmentsNote' | translate }}</span>
          </li>
        </ul>

        @for (block of overview()!.regions; track block.region.id) {
          <bba-card [heading]="block.region.code + ' · ' + block.region.name" [attr.data-region]="block.region.code">
            <div meta class="meta">
              <bba-status-tag
                [tone]="block.region.active ? 'success' : 'neutral'"
                [label]="(block.region.active ? 'org.dim.active' : 'org.dim.inactive') | translate"
              />
              <span class="text-secondary">{{
                (block.branches.length === 1 ? 'org.dim.structure.oneBranch' : 'org.dim.structure.branchCount')
                  | translate: { count: block.branches.length }
              }}</span>
              @if (session.can('dimension.update')) {
                <a
                  class="link"
                  data-testid="edit-region"
                  routerLink="/organizacion/dimensiones/sucursales"
                  [queryParams]="{ region: block.region.id }"
                  >{{ 'org.dim.edit' | translate }}</a
                >
              }
            </div>
            @if (block.branches.length === 0) {
              <p class="text-secondary">{{ 'org.dim.structure.noBranches' | translate }}</p>
            } @else {
              <bba-table [label]="'org.dim.branchesOf' | translate: { code: block.region.code, name: block.region.name }">
                <thead>
                  <tr>
                    <th scope="col" class="code">{{ 'org.dim.fields.code' | translate }}</th>
                    <th scope="col">{{ 'org.dim.fields.name' | translate }}</th>
                    <th scope="col" class="department">{{ 'org.dim.fields.department' | translate }}</th>
                    <th scope="col" class="state">{{ 'org.dim.fields.state' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (branch of block.branches; track branch.id) {
                    <tr [attr.data-code]="branch.code">
                      <th scope="row" class="mono">{{ branch.code }}</th>
                      <td>{{ branch.name }}</td>
                      <td>{{ branch.department ? ('org.dim.departments.' + branch.department | translate) : '—' }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="branch.active ? 'success' : 'neutral'"
                          [label]="(branch.active ? 'org.dim.active' : 'org.dim.inactive') | translate"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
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
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .tile {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      background: var(--bg-surface);
    }
    .figure {
      font-size: var(--font-size-title);
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .meta {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      flex-wrap: wrap;
    }
    .note {
      margin: 0;
    }
    // The same widths in every region's table, so Departamento and Estado line up from card to card (ORG-03).
    .code {
      width: 6rem;
    }
    .department {
      width: 12rem;
    }
    .state {
      width: 8rem;
    }
  `
})
export class StructurePage {
  private readonly api = inject(DimApi);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly overview = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.overview : null;
  });
  protected readonly formatCount = formatCount;

  /** What sits under a kind's active count: "todos activos", or how many the company has made inactive. */
  protected inactiveNote(inactive: number): string {
    const key =
      inactive === 0 ? 'org.dim.structure.allActive' : inactive === 1 ? 'org.dim.structure.oneInactive' : 'org.dim.structure.manyInactive';
    return this.translate.instant(key, { count: formatCount(inactive) }) as string;
  }

  constructor() {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const lists = await Promise.all(ORDER.map((entry) => loadAll(this.api, entry.kind)));
      const [regions, branches] = lists;
      this.load.set({
        state: 'ready',
        overview: {
          counts: ORDER.map((entry, index) => ({
            ...entry,
            active: lists[index].filter((value) => value.active).length,
            total: lists[index].length
          })),
          departments: new Set(branches.map((branch) => branch.department).filter((department) => !!department)).size,
          regions: regions.map((region) => ({ region, branches: branches.filter((branch) => branch.regionId === region.id) }))
        }
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
