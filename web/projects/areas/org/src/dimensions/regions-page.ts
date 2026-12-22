import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { DimensionValueResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { OrgApi } from '@bba/api/org';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  SearchComponent,
  SpinnerComponent,
  SwitchComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { KINDS, type KindConfig, nextCode } from './kinds';
import { ValueActions, loadAll } from './value-actions';
import { ValueTable } from './value-table';
import { runFromTrigger } from '../run-from-trigger';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; values: T };

/**
 * "Regiones y sucursales" (UC-DIM-001 A1, UC-DIM-002..004): the regions with their number of branches, and the branches of the
 * region chosen (`?region=<id>`, the first one by default). A branch is created inside its region, with its code beginning with
 * the region's (BR-ORG-001, BR-DIM-003). The toolbar is the other tabs': a search and "Ver inactivos" (`?q=&inactivos=1`) over the regions, and
 * the tab's one filled button, "Nueva sucursal" once a region is chosen (GAP-ORG-01).
 */
@Component({
  selector: 'bba-regions-page',
  imports: [
    ButtonComponent,
    FiltersBarComponent,
    SearchComponent,
    SwitchComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    ValueTable,
    TranslatePipe
  ],
  providers: [ValueActions],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'org.dim.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-switch [label]="'org.dim.showInactive' | translate" [control]="inactive" />
      <div actions>
        @if (session.can('dimension.create')) {
          <bba-button
            [variant]="current() ? 'outlined' : 'filled'"
            icon="add"
            data-testid="new-region"
            [label]="'org.dim.kinds.region.new' | translate"
            [disabled]="acting.running()"
            (clicked)="createRegion()"
          />
          @if (current(); as region) {
            <bba-button
              variant="filled"
              icon="add"
              data-testid="new-branch"
              [label]="'org.dim.kinds.branch.new' | translate"
              [disabled]="acting.running()"
              (clicked)="createBranch(region)"
            />
          }
        }
      </div>
    </bba-filters-bar>

    @switch (regions().state) {
      @case ('loading') {
        <bba-spinner [label]="'org.dim.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(regions()).error" (retry)="reload()" />
      }
      @default {
        <section class="block" aria-labelledby="regions-heading">
          <div class="block-head">
            <h2 id="regions-heading" class="text-title">{{ 'org.dim.kinds.region.plural' | translate }}</h2>
          </div>
          @if (regionList().length === 0) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="account_tree"
                [title]="'org.dim.kinds.region.emptyTitle' | translate"
                [body]="'org.dim.emptyBody' | translate"
              />
            }
          } @else {
            <bba-value-table
              [config]="regionKind"
              [values]="regionList()"
              [label]="'org.dim.kinds.region.plural' | translate"
              [canUpdate]="session.can('dimension.update')"
              [canDelete]="session.can('dimension.delete')"
              [busy]="actions.busy()"
              [locked]="acting.running()"
              [selectable]="true"
              [selected]="current()?.id ?? null"
              (select)="choose($event)"
              (edit)="edit(regionKind, $event)"
              (toggle)="toggle(regionKind, $event)"
              (remove)="remove(regionKind, $event)"
            />
          }
        </section>

        @if (current(); as region) {
          <section class="block" aria-labelledby="branches-heading" data-testid="branches-block">
            <div class="block-head">
              <h2 id="branches-heading" class="text-title">
                {{ 'org.dim.branchesOf' | translate: { code: region.code, name: region.name } }}
              </h2>
            </div>
            <p class="text-secondary">{{ 'org.dim.branchCodeNote' | translate }}</p>
            @switch (branches().state) {
              @case ('loading') {
                <bba-spinner [label]="'org.dim.loading' | translate" />
              }
              @case ('error') {
                <bba-error-state [error]="$any(branches()).error" (retry)="loadBranches()" />
              }
              @default {
                @if ($any(branches()).values.length === 0) {
                  <bba-empty-state
                    icon="domain"
                    [title]="'org.dim.kinds.branch.emptyTitle' | translate"
                    [body]="'org.dim.emptyBody' | translate"
                  />
                } @else {
                  <bba-value-table
                    [config]="branchKind"
                    [values]="$any(branches()).values"
                    [establishmentNames]="establishmentNames()"
                    [label]="'org.dim.branchesOf' | translate: { code: region.code, name: region.name }"
                    [canUpdate]="session.can('dimension.update')"
                    [canDelete]="session.can('dimension.delete')"
                    [busy]="actions.busy()"
                    [locked]="acting.running()"
                    (edit)="edit(branchKind, $event)"
                    (toggle)="toggle(branchKind, $event)"
                    (remove)="remove(branchKind, $event)"
                  />
                }
              }
            }
          </section>
        }
      }
    }
  `,
  styles: `
    .search {
      flex: 1 1 16rem;
    }
    :host,
    .block {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    :host {
      gap: var(--space-6);
    }
    .block-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      flex-wrap: wrap;
    }
    h2 {
      margin: 0;
    }
  `
})
export class RegionsPage implements OnInit {
  readonly region = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly inactivos = input<string | undefined>();

  private readonly api = inject(DimApi);
  private readonly org = inject(OrgApi);
  private readonly router = inject(Router);
  protected readonly actions = inject(ValueActions);
  protected readonly session = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);

  protected readonly regionKind = KINDS.regions;
  protected readonly branchKind = KINDS.branches;
  protected readonly regions = signal<Load<DimensionValueResponse[]>>({ state: 'loading' });
  protected readonly branches = signal<Load<DimensionValueResponse[]>>({ state: 'loading' });
  protected readonly inactive = new FormControl(false, { nonNullable: true });
  protected readonly showInactive = computed(() => this.inactivos() === '1');
  protected readonly filtered = computed(() => !!this.q());
  /** The regions the toolbar leaves: the active ones unless "Ver inactivos", and those whose code or name has the search text. */
  protected readonly regionList = computed(() => {
    const regions = this.regions();
    if (regions.state !== 'ready') return [];
    const needle = (this.q() ?? '').trim().toLowerCase();
    return regions.values.filter(
      (region) =>
        (this.showInactive() || region.active) && (needle === '' || `${region.code} ${region.name}`.toLowerCase().includes(needle))
    );
  });
  protected readonly current = computed(() => {
    const list = this.regionList();
    return list.find((region) => region.id === this.region()) ?? list[0] ?? null;
  });
  /** The establishments' names by code, for the branches' column (GAP-ORG-04); a failure leaves the codes alone. */
  protected readonly establishmentNames = signal<Record<string, string>>({});
  protected readonly acting = new ActionLock();
  private generation = 0;

  ngOnInit(): void {
    this.inactive.setValue(this.showInactive(), { emitEvent: false });
    this.inactive.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ inactivos: value ? '1' : null }));
  }

  constructor() {
    void this.reload();
    void this.loadEstablishmentNames();
    effect(() => {
      this.current();
      untracked(() => void this.loadBranches());
    });
  }

  protected async reload(): Promise<void> {
    if (this.regions().state !== 'ready') this.regions.set({ state: 'loading' });
    try {
      this.regions.set({ state: 'ready', values: await loadAll(this.api, 'regions') });
    } catch (error) {
      this.regions.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadEstablishmentNames(): Promise<void> {
    try {
      const company = await firstValueFrom(this.org.getCompany());
      this.establishmentNames.set(Object.fromEntries(company.establishments.map((item) => [String(item.code), item.name])));
    } catch {
      // The column keeps the code alone.
    }
  }

  protected async loadBranches(): Promise<void> {
    const region = this.current();
    if (!region) return;
    const generation = ++this.generation;
    if (this.branches().state !== 'ready') this.branches.set({ state: 'loading' });
    try {
      const values = await loadAll(this.api, 'branches', { regionId: region.id });
      if (generation === this.generation) this.branches.set({ state: 'ready', values });
    } catch (error) {
      if (generation === this.generation) this.branches.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected search(text: string): void {
    this.navigate({ q: text.trim() === '' ? null : text.trim() });
  }

  protected clearFilters(): void {
    this.navigate({ q: null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected choose(region: DimensionValueResponse): void {
    void this.router.navigate([], { queryParams: { region: region.id }, queryParamsHandling: 'merge' });
  }

  protected createRegion(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const proposed = nextCode(this.regionList(), this.regionKind.codeLength);
      if (await this.actions.edit({ config: this.regionKind, value: null, proposedCode: proposed, region: null })) await this.reload();
    });
  }

  protected createBranch(region: DimensionValueResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const all = await loadAll(this.api, 'branches', { regionId: region.id }).catch(() => []);
      const proposed = nextCode(all, this.branchKind.codeLength, region.code);
      if (await this.actions.edit({ config: this.branchKind, value: null, proposedCode: proposed, region })) await this.refreshAll();
    });
  }

  protected edit(config: KindConfig, value: DimensionValueResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const region = config.kind === 'branches' ? this.current() : null;
      if (await this.actions.edit({ config, value, proposedCode: null, region })) await this.refreshAll();
    });
  }

  protected async toggle(config: KindConfig, value: DimensionValueResponse): Promise<void> {
    await this.actions.toggle(config, value, () => this.refreshAll());
  }

  protected async remove(config: KindConfig, value: DimensionValueResponse): Promise<void> {
    await this.actions.remove(config, value, () => this.refreshAll());
  }

  /** A branch changes its region's count, so both lists reload. */
  private async refreshAll(): Promise<void> {
    await this.reload();
    await this.loadBranches();
  }
}
