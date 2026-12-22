import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { DimensionValueResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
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
import { type DimensionKind, KINDS, nextCode } from './kinds';
import { ValueActions, loadAll } from './value-actions';
import { ValueTable } from './value-table';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; values: DimensionValueResponse[] };

/**
 * One tab of cost centres, business lines or projects (UC-DIM-001..004): the active values in code order, a search, and
 * "Ver inactivos", all in the URL (`?q=ven&inactivos=1`). Creating, editing, inactivating and deleting by permission.
 */
@Component({
  selector: 'bba-values-page',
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
            variant="filled"
            icon="add"
            data-testid="new-value"
            [label]="'org.dim.kinds.' + config().key + '.new' | translate"
            [disabled]="acting.running()"
            (clicked)="create()"
          />
        }
      </div>
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'org.dim.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).values.length === 0) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="account_tree"
              [title]="'org.dim.kinds.' + config().key + '.emptyTitle' | translate"
              [body]="'org.dim.emptyBody' | translate"
            />
          }
        } @else {
          <bba-value-table
            [config]="config()"
            [values]="$any(load()).values"
            [label]="'org.dim.kinds.' + config().key + '.plural' | translate"
            [canUpdate]="session.can('dimension.update')"
            [canDelete]="session.can('dimension.delete')"
            [busy]="actions.busy()"
            [locked]="acting.running()"
            (edit)="edit($event)"
            (toggle)="toggle($event)"
            (remove)="remove($event)"
          />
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
    .search {
      flex: 1 1 16rem;
    }
  `
})
export class ValuesPage implements OnInit {
  /** From the route's data: which kind this tab lists. */
  readonly kind = input.required<DimensionKind>();
  readonly q = input<string | undefined>();
  readonly inactivos = input<string | undefined>();

  private readonly api = inject(DimApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly actions = inject(ValueActions);
  protected readonly session = inject(SessionStore);

  protected readonly config = computed(() => KINDS[this.kind()]);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly inactive = new FormControl(false, { nonNullable: true });
  protected readonly showInactive = computed(() => this.inactivos() === '1');
  protected readonly filtered = computed(() => !!this.q());
  protected readonly acting = new ActionLock();
  private generation = 0;

  constructor() {
    effect(() => {
      this.kind();
      this.q();
      this.showInactive();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.inactive.setValue(this.showInactive(), { emitEvent: false });
    this.inactive.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ inactivos: value ? '1' : null }));
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const values = await loadAll(this.api, this.kind(), {
        ...(this.showInactive() ? {} : { active: true }),
        ...(this.q() ? { q: this.q() } : {})
      });
      if (generation === this.generation) this.load.set({ state: 'ready', values });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected search(text: string): void {
    this.navigate({ q: text.trim() === '' ? null : text.trim() });
  }

  protected clearFilters(): void {
    this.navigate({ q: null });
  }

  protected create(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      // The code proposed is the next free one among every value of the kind, inactive ones included.
      const all = await loadAll(this.api, this.kind()).catch(() => []);
      if (
        await this.actions.edit({ config: this.config(), value: null, proposedCode: nextCode(all, this.config().codeLength), region: null })
      ) {
        await this.reload();
      }
    });
  }

  protected edit(value: DimensionValueResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      if (await this.actions.edit({ config: this.config(), value, proposedCode: null, region: null })) await this.reload();
    });
  }

  protected async toggle(value: DimensionValueResponse): Promise<void> {
    await this.actions.toggle(this.config(), value, () => this.reload());
  }

  protected async remove(value: DimensionValueResponse): Promise<void> {
    await this.actions.remove(this.config(), value, () => this.reload());
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}
