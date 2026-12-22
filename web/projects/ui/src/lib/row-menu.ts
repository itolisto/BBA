import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatIconButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { RouterLink } from '@angular/router';

/** One action of a row menu: a button (`selected` answers its id) or, with `route`, a link to another page. */
export interface RowMenuItem {
  /** What `selected` answers; the test id is `row-menu-<id>` unless `testId` says otherwise. */
  readonly id: string;
  /** Already translated: a verb ("Fijar precio", "Desactivar"). */
  readonly label: string;
  /** Material Symbols name. */
  readonly icon?: string;
  /** `warn` for what removes access or changes the books: the item reads in the warn colour (destructive-actions.md). */
  readonly tone?: 'default' | 'warn';
  readonly disabled?: boolean;
  readonly testId?: string;
  /** A link to another page instead of an action; `state` carries the origin (`OriginNav.from()`). */
  readonly route?: readonly (string | number)[];
  readonly queryParams?: Readonly<Record<string, string>>;
  readonly state?: Record<string, unknown>;
}

/**
 * The actions of one row of a list, behind a "more" icon (components.md, "Actions", `bba-row-menu`; INVENTORY-11, AUTH-07): the two or
 * more actions of a row that would double its height, or the destructive one that should not stand beside the common one. A single
 * safe action stays a visible button. `ariaLabel` names the row ("Acciones de María López"), already translated. Items with `route`
 * are links; the rest answer through `selected`. With no item the menu is not drawn.
 */
@Component({
  selector: 'bba-row-menu',
  imports: [MatIconButton, MatIcon, MatMenu, MatMenuItem, MatMenuTrigger, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (items().length > 0) {
      <button type="button" mat-icon-button data-testid="row-menu" [matMenuTriggerFor]="menu" [attr.aria-label]="ariaLabel()">
        <mat-icon aria-hidden="true">more_vert</mat-icon>
      </button>
      <mat-menu #menu="matMenu" xPosition="before">
        @for (item of items(); track item.id) {
          @if (item.route) {
            <a
              mat-menu-item
              [class.warn]="item.tone === 'warn'"
              [routerLink]="item.route"
              [queryParams]="item.queryParams"
              [state]="item.state"
              [attr.data-testid]="item.testId ?? 'row-menu-' + item.id"
            >
              @if (item.icon) {
                <mat-icon aria-hidden="true">{{ item.icon }}</mat-icon>
              }
              <span>{{ item.label }}</span>
            </a>
          } @else {
            <button
              type="button"
              mat-menu-item
              [class.warn]="item.tone === 'warn'"
              [disabled]="item.disabled ?? false"
              [attr.data-testid]="item.testId ?? 'row-menu-' + item.id"
              (click)="selected.emit(item.id)"
            >
              @if (item.icon) {
                <mat-icon aria-hidden="true">{{ item.icon }}</mat-icon>
              }
              <span>{{ item.label }}</span>
            </button>
          }
        }
      </mat-menu>
    }
  `,
  styles: `
    :host {
      display: inline-flex;
    }
    .warn {
      --mat-menu-item-label-text-color: var(--danger);
      --mat-menu-item-icon-color: var(--danger);
    }
  `
})
export class RowMenuComponent {
  readonly items = input.required<readonly RowMenuItem[]>();
  /** The trigger's accessible name, already translated and naming the row. */
  readonly ariaLabel = input.required<string>();
  readonly selected = output<string>();
}
