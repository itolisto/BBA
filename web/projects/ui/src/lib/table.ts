import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';

/**
 * A data table (components.md, "Data tables"): the `.data-table` styles in a wrapper that scrolls the table, never the page, a caption
 * for screen readers, sortable column headers (`th[bba-sort-header]`) and a previous/next pager. Rows and cells are the screen's own
 * `<thead>` and `<tbody>`, projected into the table. The sort is the API's wire form (`date`, `-date`); the screen keeps it in the URL
 * and reloads on `sortChange`, so sorting and paging always happen on the server.
 */
@Component({
  selector: 'bba-table',
  imports: [ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="table-wrap" [class.sticky-head]="stickyHead()">
      <table class="data-table">
        <caption class="sr-only">
          {{
            label()
          }}
        </caption>
        <ng-content />
      </table>
    </div>
    @if (paged()) {
      <nav class="pager" [attr.aria-label]="'ui.table.pages' | translate">
        <bba-button
          variant="text"
          icon="chevron_left"
          [label]="'ui.table.previous' | translate"
          [disabled]="page() <= 1"
          (clicked)="pageChange.emit(page() - 1)"
        />
        <span class="text-secondary">{{ 'ui.table.page' | translate: { page: page() } }}</span>
        <bba-button
          variant="text"
          icon="chevron_right"
          [label]="'ui.table.next' | translate"
          [disabled]="!hasNext()"
          (clicked)="pageChange.emit(page() + 1)"
        />
      </nav>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .pager {
      display: flex;
      align-items: center;
      justify-content: center;
      gap: var(--space-3);
    }
  `
})
export class TableComponent {
  /** What the table lists, read by screen readers as its caption. */
  readonly label = input.required<string>();
  /** The current sort in the API's form (`date`, `-number`); null for a table without sortable columns. */
  readonly sort = input<string | null>(null);
  /** A long table scrolls inside its wrapper and keeps its column headers in view (UC-REP-016's cells). */
  readonly stickyHead = input(false);
  /** Shows the pager when true. */
  readonly paged = input(false);
  readonly page = input(1);
  readonly hasNext = input(false);
  /** The sort the user asked for: the same field again reverses the direction. */
  readonly sortChange = output<string>();
  readonly pageChange = output<number>();

  /** Called by a sort header: ascending first, then descending. */
  toggle(field: string): void {
    this.sortChange.emit(this.sort() === field ? `-${field}` : field);
  }
}

/**
 * A sortable column header: `<th bba-sort-header="date" [label]="...">`. The whole label is a button; `aria-sort` and the arrow
 * follow the table's sort.
 */
@Component({
  selector: 'th[bba-sort-header]',
  imports: [MatIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { scope: 'col', '[attr.aria-sort]': 'state()' },
  template: `
    <button type="button" class="sort" (click)="table.toggle(field())">
      <span>{{ label() }}</span>
      @if (state() !== 'none') {
        <mat-icon aria-hidden="true">{{ state() === 'ascending' ? 'arrow_upward' : 'arrow_downward' }}</mat-icon>
      }
    </button>
  `,
  styles: `
    .sort {
      all: unset;
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      cursor: pointer;
      font: inherit;
      color: inherit;
      &:focus-visible {
        outline: 2px solid var(--focus-ring);
        outline-offset: 2px;
        border-radius: var(--radius-sm);
      }
      &:hover {
        color: var(--text-primary);
      }
    }
    mat-icon {
      width: var(--icon-sm);
      height: var(--icon-sm);
      font-size: var(--icon-sm);
    }
  `
})
export class SortHeaderComponent {
  readonly field = input.required<string>({ alias: 'bba-sort-header' });
  readonly label = input.required<string>();
  protected readonly table = inject(TableComponent);

  protected readonly state = computed<'ascending' | 'descending' | 'none'>(() => {
    const sort = this.table.sort();
    if (sort === this.field()) return 'ascending';
    if (sort === `-${this.field()}`) return 'descending';
    return 'none';
  });
}
