import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { EffectiveRef } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  type FilterRailItem,
  FilterRailComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  TreeCellDirective,
  TreeTableComponent,
  WorkspaceComponent,
  dialogSize,
  formatCount
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  ACCOUNT_KINDS,
  type CatalogueNode,
  type CatalogueRow,
  MAX_LEVEL,
  allExpandable,
  ancestorsOf,
  buildCatalogue,
  productsUnder,
  visibleRows
} from './catalogue-tree';
import { ClassDialog, type ClassDialogData } from './class-dialog';
import { loadCatalogue } from './item-account-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; nodes: CatalogueNode[] };

const ALL = 'todo';

/**
 * "Clases y familias" (UC-INV-012..014): the item catalogue as a tree, one class at a time from the rail or all of it, with the
 * card of the selected node: its own accounts and business line, the ones that apply (its own, a node above's or the system
 * role's, BR-INV-015) and its counts. The class and the node are in the URL (`?clase=AB&nodo=<id>`). "Nuevo" creates a class, or a
 * family or subfamily under the selected node (`item_class.create`); "Editar", "Desactivar" and "Activar" change the selected
 * node (`item_class.update`). An inactive node stays listed.
 */
@Component({
  selector: 'bba-catalogue-page',
  imports: [
    PageHeaderComponent,
    WorkspaceComponent,
    FilterRailComponent,
    TreeTableComponent,
    TreeCellDirective,
    SearchComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.catalogue.title' | translate" [subtitle]="'inventory.catalogue.subtitle' | translate">
      <div actions>
        @if (session.can('item_class.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-class"
            [disabled]="acting.running()"
            [label]="'inventory.catalogue.newClass' | translate"
            (clicked)="create(null)"
          />
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.catalogue.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (tree().roots.length === 0) {
          <bba-empty-state
            icon="account_tree"
            [title]="'inventory.catalogue.emptyTitle' | translate"
            [body]="'inventory.catalogue.emptyBody' | translate"
          />
        } @else {
          <bba-workspace>
            <div rail>
              <bba-filter-rail
                [label]="'inventory.catalogue.classes' | translate"
                [items]="railItems()"
                [selected]="classFilter()"
                (selectedChange)="chooseClass($event)"
              />
            </div>

            <section main [attr.aria-label]="'inventory.catalogue.treeLabel' | translate">
              <div class="toolbar">
                <bba-search
                  class="search"
                  [label]="'inventory.catalogue.search' | translate"
                  [value]="search()"
                  (valueChange)="search.set($event)"
                />
                <bba-button
                  variant="text"
                  size="sm"
                  icon="unfold_more"
                  [label]="'inventory.catalogue.expandAll' | translate"
                  (clicked)="expandAll()"
                />
                <bba-button
                  variant="text"
                  size="sm"
                  icon="unfold_less"
                  [label]="'inventory.catalogue.collapseAll' | translate"
                  (clicked)="collapseAll()"
                />
              </div>
              @if (rows().length === 0) {
                <bba-empty-state variant="filtered" (clearFilters)="search.set('')" />
              } @else {
                <bba-tree-table
                  data-testid="catalogue-tree"
                  [label]="'inventory.catalogue.treeLabel' | translate"
                  [rows]="rows()"
                  [selected]="selectedId()"
                  (selectedChange)="select($event)"
                  (toggled)="toggle($event)"
                >
                  <ng-template bbaTreeCell let-row>
                    <span class="code mono" [attr.data-path]="row.node.path">{{ row.node.code }}</span>
                    <span class="name">{{ row.node.name }}</span>
                    <span class="tags">
                      @if (!row.node.active) {
                        <bba-status-tag tone="neutral" [label]="'inventory.state.inactive' | translate" />
                      }
                      <span class="text-caption count">{{ productsText(under(row.node.id)) }}</span>
                    </span>
                  </ng-template>
                </bba-tree-table>
              }
            </section>

            <div record>
              @if (selected(); as node) {
                <bba-card [heading]="node.name" data-testid="class-card">
                  <div class="card-head">
                    <span class="mono path">{{ node.path }}</span>
                    <bba-status-tag
                      data-testid="class-status"
                      [tone]="node.active ? 'success' : 'neutral'"
                      [label]="(node.active ? 'inventory.state.active' : 'inventory.state.inactive') | translate"
                    />
                  </div>
                  <bba-key-value data-testid="class-facts" [items]="facts(node)" />
                  <h3 class="text-section">{{ 'inventory.catalogue.card.applies' | translate }}</h3>
                  <bba-key-value data-testid="class-accounts" [items]="accountItems(node)" />
                  @if (node.branchSalesAccounts.length > 0) {
                    <h3 class="text-section">{{ 'inventory.catalogue.card.branchAccounts' | translate }}</h3>
                    <bba-key-value data-testid="class-branch-accounts" [items]="branchItems(node)" />
                  }
                  <div class="card-actions">
                    @if (session.can('item_class.update')) {
                      <bba-button
                        variant="outlined"
                        icon="edit"
                        data-testid="edit-class"
                        [disabled]="acting.running()"
                        [label]="'inventory.catalogue.card.edit' | translate"
                        (clicked)="edit(node)"
                      />
                    }
                    @if (session.can('item_class.create') && node.active && node.level < maxLevel) {
                      <bba-button
                        variant="outlined"
                        icon="add"
                        data-testid="new-child"
                        [disabled]="acting.running()"
                        [label]="'inventory.catalogue.card.newChild.' + (node.level + 1) | translate"
                        (clicked)="create(node)"
                      />
                    }
                    @if (session.can('item_class.update')) {
                      @if (node.active) {
                        <bba-button
                          variant="outlined"
                          tone="warn"
                          icon="block"
                          data-testid="deactivate-class"
                          [disabled]="acting.running()"
                          [label]="'inventory.catalogue.card.deactivate' | translate"
                          (clicked)="setActive(node, false)"
                        />
                      } @else {
                        <bba-button
                          variant="outlined"
                          icon="restart_alt"
                          data-testid="activate-class"
                          [disabled]="acting.running()"
                          [label]="'inventory.catalogue.card.activate' | translate"
                          (clicked)="setActive(node, true)"
                        />
                      }
                    }
                  </div>
                </bba-card>
              } @else {
                <bba-card>
                  <p class="text-secondary hint">{{ 'inventory.catalogue.card.none' | translate }}</p>
                </bba-card>
              }
            </div>
          </bba-workspace>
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
    .toolbar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-3);
      border-bottom: 1px solid var(--border);
    }
    .search {
      flex: 1 1 16rem;
    }
    .code {
      min-width: 3.5rem;
      color: var(--text-secondary);
    }
    .name {
      flex: 1 1 auto;
      min-width: 0;
      color: var(--text-primary);
    }
    .tags {
      display: inline-flex;
      align-items: center;
      gap: var(--space-2);
      margin-left: auto;
      padding-right: var(--space-3);
    }
    .count {
      color: var(--text-secondary);
      white-space: nowrap;
    }
    .card-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-3);
    }
    .path {
      color: var(--text-secondary);
    }
    h3 {
      margin: var(--space-4) 0 var(--space-2);
    }
    .card-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin-top: var(--space-4);
    }
    .hint {
      margin: 0;
    }
  `
})
export class CataloguePage {
  /** The class shown, by its code (`?clase=AB`); none for the whole catalogue. */
  readonly clase = input<string | undefined>();
  /** The selected node (`?nodo=<id>`). */
  readonly nodo = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  /** The tree's actions wait while a node is saved and the tree read again. */
  protected readonly acting = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly session = inject(SessionStore);

  protected readonly maxLevel = MAX_LEVEL;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly search = signal('');
  protected readonly expanded = signal<Set<string>>(new Set());
  protected readonly selectedId = signal<string | null>(null);
  protected readonly classFilter = signal<string>(ALL);

  protected readonly tree = computed(() => {
    const load = this.load();
    return buildCatalogue(load.state === 'ready' ? load.nodes : []);
  });
  protected readonly rows = computed<CatalogueRow[]>(() =>
    visibleRows(this.tree(), this.expanded(), this.search(), this.classFilter() === ALL ? null : this.classFilter())
  );
  protected readonly selected = computed(() => {
    const id = this.selectedId();
    return id ? (this.tree().byId.get(id) ?? null) : null;
  });
  protected readonly railItems = computed<FilterRailItem[]>(() => {
    const tree = this.tree();
    const total = [...tree.byId.values()].reduce((sum, node) => sum + node.productCount, 0);
    return [
      {
        id: ALL,
        label: this.t('catalogue.all'),
        detail: this.translate.instant('inventory.catalogue.allDetail', { count: formatCount(total) }) as string
      },
      ...tree.roots.map((root) => ({
        id: root.code,
        label: `${root.code} ${root.name}`,
        detail: this.productsText(productsUnder(tree, root.id))
      }))
    ];
  });

  constructor() {
    void this.reload();
    // The URL is the state: a class and a node chosen there (a reload, a link) are shown with their ancestors open.
    effect(() => {
      const clase = this.clase();
      const nodo = this.nodo() ?? null;
      const tree = this.tree();
      untracked(() => {
        this.classFilter.set(clase && tree.roots.some((root) => root.code === clase) ? clase : ALL);
        if (nodo && tree.byId.has(nodo)) {
          this.selectedId.set(nodo);
          this.expanded.update((open) => new Set([...open, ...ancestorsOf(tree, nodo)]));
        }
      });
    });
  }

  protected productsText(count: number): string {
    return this.translate.instant(count === 1 ? 'inventory.catalogue.productsOne' : 'inventory.catalogue.products', {
      count: formatCount(count)
    }) as string;
  }

  /** The products on a node and under it, as the tree row shows them. */
  protected under(id: string): number {
    return productsUnder(this.tree(), id);
  }

  protected chooseClass(id: string): void {
    this.classFilter.set(id);
    const root = this.tree().roots.find((node) => node.code === id);
    if (root) this.expanded.update((open) => new Set([...open, root.id]));
    this.navigate();
  }

  protected select(id: string | null): void {
    this.selectedId.set(id);
    this.navigate();
  }

  protected toggle(id: string): void {
    this.expanded.update((open) => {
      const next = new Set(open);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  protected collapseAll(): void {
    this.expanded.set(new Set());
  }

  protected expandAll(): void {
    this.expanded.set(allExpandable(this.tree()));
  }

  protected facts(node: CatalogueNode): KeyValueItem[] {
    const parent = node.parentId ? this.tree().byId.get(node.parentId) : undefined;
    return [
      { label: this.t('catalogue.fields.level'), value: this.t(`catalogue.level.${node.level}`) },
      { label: this.t('catalogue.fields.parent'), value: parent ? `${parent.path} ${parent.name}` : null },
      { label: this.t('catalogue.card.children'), value: formatCount(node.childCount) },
      { label: this.t('catalogue.card.productsHere'), value: formatCount(node.productCount) }
    ];
  }

  /** The accounts and the business line that apply, each with where it comes from (UC-INV-012 A1). */
  protected accountItems(node: CatalogueNode): KeyValueItem[] {
    const item = (key: string, ref: EffectiveRef | null | undefined, none: string): KeyValueItem => ({
      label: this.t(`catalogue.fields.${key}`),
      value: ref ? `${ref.code} ${ref.name}` : this.t(none),
      mono: false,
      ...(ref?.source
        ? { tag: { tone: ref.source === 'NODE' ? 'accent' : 'neutral', label: this.t(`catalogue.source.${ref.source}`) } }
        : {})
    });
    const effective = node.effective;
    return [
      ...ACCOUNT_KINDS.map((kind) => item(kind.key, effective?.[kind.key], 'catalogue.card.noAccount')),
      item('businessLine', effective?.businessLine, 'catalogue.card.noBusinessLine')
    ];
  }

  /** T-PRICE stage 4 (R-21 b): the node's sales account per branch, by branch code. */
  protected branchItems(node: CatalogueNode): KeyValueItem[] {
    return node.branchSalesAccounts.map((row) => ({
      label: `${row.branch.code} ${row.branch.name}`,
      value: `${row.salesAccount.code} ${row.salesAccount.name}`,
      mono: false
    }));
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', nodes: await loadCatalogue(this.api) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-INV-013: a class, or a family or subfamily under [parent]. */
  protected create(parent: CatalogueNode | null): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await this.open({ node: null, parent });
      if (!saved) return;
      this.toast.success(`inventory.catalogue.done.created.${saved.level}`);
      await this.reload();
      this.reveal(saved);
    });
  }

  /** UC-INV-014. */
  protected edit(node: CatalogueNode): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await this.open({ node, parent: null });
      if (saved && saved.version !== node.version) this.toast.success('inventory.catalogue.done.saved');
      // A refused save may have reloaded the node inside the dialog (412): the tree shows what is stored now.
      await this.reload();
    });
  }

  /** UC-INV-014: "Desactivar" (its products keep the class, A2) and "Activar". */
  protected async setActive(node: CatalogueNode, active: boolean): Promise<void> {
    const verb = active ? 'activate' : 'deactivate';
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: `inventory.catalogue.confirm.${verb}.title`,
        message: `inventory.catalogue.confirm.${verb}.message`,
        params: { path: node.path, name: node.name, count: formatCount(node.productCount) },
        tone: active ? 'default' : 'warn',
        confirmLabel: `inventory.catalogue.confirm.${verb}.confirm`,
        icon: active ? 'restart_alt' : 'block',
        refresh: () => this.reload(),
        action: () =>
          firstValueFrom(this.api.updateItemClass({ path: { id: node.id }, header: { 'If-Match': `"${node.version}"` } }, { active }))
      })
    );
    // After a success the confirmation has already read the tree again.
    if (done) this.toast.success(`inventory.catalogue.done.${verb}`);
    else await this.reload();
  }

  private async open(data: Omit<ClassDialogData, 'nodes'>): Promise<CatalogueNode | undefined> {
    const load = this.load();
    const nodes = load.state === 'ready' ? load.nodes : [];
    return firstValueFrom(
      this.dialog
        .open<ClassDialog, ClassDialogData, CatalogueNode>(ClassDialog, {
          ...dialogSize('md'),
          data: { ...data, nodes },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
  }

  /** Selects a node just created, with its ancestors open and its class shown. */
  private reveal(node: CatalogueNode): void {
    const tree = this.tree();
    const classCode = node.path.split('/')[0];
    if (this.classFilter() !== ALL && this.classFilter() !== classCode) this.classFilter.set(classCode);
    this.expanded.update((open) => new Set([...open, ...ancestorsOf(tree, node.id)]));
    this.selectedId.set(node.id);
    this.navigate();
  }

  private navigate(): void {
    void this.router.navigate([], {
      queryParams: { clase: this.classFilter() === ALL ? undefined : this.classFilter(), nodo: this.selectedId() ?? undefined },
      replaceUrl: true
    });
  }

  private t(key: string): string {
    return this.translate.instant(`inventory.${key}`) as string;
  }
}
