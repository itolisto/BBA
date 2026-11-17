import { NgTemplateOutlet } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  Directive,
  ElementRef,
  Injector,
  TemplateRef,
  afterNextRender,
  computed,
  contentChild,
  inject,
  input,
  model,
  output,
  signal
} from '@angular/core';
import { MatIcon } from '@angular/material/icon';

/** One visible row of a tree, already flattened in display order by the feature. */
export interface TreeRow {
  readonly id: string;
  /** 1 for a root. */
  readonly level: number;
  readonly expandable: boolean;
  readonly expanded: boolean;
}

/** The content of a row: `<ng-template bbaTreeCell let-row>…</ng-template>`. */
@Directive({ selector: 'ng-template[bbaTreeCell]' })
export class TreeCellDirective {
  readonly template = inject<TemplateRef<{ $implicit: TreeRow }>>(TemplateRef);
}

/**
 * The chart-of-accounts tree (components.md, "Tables and lists"): level indent, expand and collapse, one selected row
 * (`bg-selected` plus `aria-selected`), and the keyboard of an ARIA tree: Up and Down move, Right expands or enters, Left collapses
 * or goes to the parent, Home and End, Enter or Space selects. The feature owns which rows are visible; the tree only renders them.
 */
@Component({
  selector: 'bba-tree-table',
  imports: [NgTemplateOutlet, MatIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div role="tree" [attr.aria-label]="label()" (keydown)="onKey($event)">
      @for (row of rows(); track row.id) {
        <div
          class="row"
          role="treeitem"
          [attr.aria-level]="row.level"
          [attr.aria-expanded]="row.expandable ? row.expanded : null"
          [attr.aria-selected]="row.id === selected()"
          [attr.tabindex]="row.id === focusId() ? 0 : -1"
          [attr.data-id]="row.id"
          [style.--level]="row.level"
          (click)="choose(row)"
          (focus)="focused.set(row.id)"
        >
          <span class="toggle" aria-hidden="true" (click)="toggleFromMouse($event, row)">
            @if (row.expandable) {
              <mat-icon>{{ row.expanded ? 'expand_more' : 'chevron_right' }}</mat-icon>
            }
          </span>
          @if (cell(); as cell) {
            <ng-container *ngTemplateOutlet="cell.template; context: { $implicit: row }" />
          }
        </div>
      }
    </div>
  `,
  styles: `
    [role='tree'] {
      display: flex;
      flex-direction: column;
    }
    .row {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      min-height: var(--row-height);
      padding-inline: calc(var(--space-4) * (var(--level) - 1) + var(--space-2)) var(--space-3);
      border-bottom: 1px solid var(--border);
      cursor: pointer;
    }
    .row:hover {
      background: var(--bg-sunken);
    }
    .row[aria-selected='true'] {
      background: var(--bg-selected);
    }
    .row:focus-visible {
      outline-offset: calc(var(--focus-ring-width) * -1);
    }
    .toggle {
      display: inline-flex;
      width: var(--icon-md);
      flex: 0 0 auto;
      color: var(--text-secondary);
    }
    .toggle mat-icon {
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
  `
})
export class TreeTableComponent {
  readonly label = input.required<string>();
  readonly rows = input.required<readonly TreeRow[]>();
  readonly selected = model<string | null>(null);
  readonly toggled = output<string>();

  protected readonly cell = contentChild(TreeCellDirective);
  protected readonly focused = signal<string | null>(null);
  /** The row that holds the tab stop: the focused one, else the selected one, else the first. */
  protected readonly focusId = computed(() => {
    const ids = new Set(this.rows().map((row) => row.id));
    const focused = this.focused();
    if (focused && ids.has(focused)) return focused;
    const selected = this.selected();
    if (selected && ids.has(selected)) return selected;
    return this.rows()[0]?.id ?? null;
  });

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  protected choose(row: TreeRow): void {
    this.focused.set(row.id);
    this.selected.set(row.id);
  }

  protected toggleFromMouse(event: MouseEvent, row: TreeRow): void {
    if (!row.expandable) return;
    event.stopPropagation();
    this.toggled.emit(row.id);
  }

  protected onKey(event: KeyboardEvent): void {
    const rows = this.rows();
    const index = rows.findIndex((row) => row.id === this.focusId());
    if (index < 0) return;
    const row = rows[index];
    let target: TreeRow | undefined;
    switch (event.key) {
      case 'ArrowDown':
        target = rows[index + 1];
        break;
      case 'ArrowUp':
        target = rows[index - 1];
        break;
      case 'Home':
        target = rows[0];
        break;
      case 'End':
        target = rows[rows.length - 1];
        break;
      case 'ArrowRight':
        if (row.expandable && !row.expanded) this.toggled.emit(row.id);
        else if (row.expandable) target = rows[index + 1];
        break;
      case 'ArrowLeft':
        if (row.expandable && row.expanded) this.toggled.emit(row.id);
        else
          target = rows
            .slice(0, index)
            .reverse()
            .find((candidate) => candidate.level < row.level);
        break;
      case 'Enter':
      case ' ':
        this.selected.set(row.id);
        break;
      default:
        return;
    }
    event.preventDefault();
    if (target) this.moveFocus(target.id);
  }

  private moveFocus(id: string): void {
    this.focused.set(id);
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(`[data-id="${CSS.escape(id)}"]`)?.focus(), {
      injector: this.injector
    });
  }
}
