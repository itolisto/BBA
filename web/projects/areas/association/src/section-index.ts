import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** One entry of a page's in-page index: the id of the section's element and its name. */
export interface SectionIndexItem {
  readonly id: string;
  readonly label: string;
}

/**
 * The in-page index of a long record page (UX audit: the loan request and the planilla run to thousands of pixels): a row of links to
 * the page's sections, each scrolling to the element with the section's id. A link, not a route: nothing is added to the address,
 * and the focus moves to the section so a keyboard user lands where the page scrolled. Print hides it.
 */
@Component({
  selector: 'bba-section-index',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nav [attr.aria-label]="label()">
      <span class="text-secondary">{{ label() }}</span>
      <ul>
        @for (item of items(); track item.id) {
          <li>
            <a class="link" [href]="'#' + item.id" [attr.data-section]="item.id" (click)="go($event, item.id)">{{ item.label }}</a>
          </li>
        }
      </ul>
    </nav>
  `,
  styles: `
    nav {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    ul {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    @media print {
      nav {
        display: none;
      }
    }
  `
})
export class SectionIndex {
  /** The index's accessible name and its visible lead ("En esta página"). */
  readonly label = input.required<string>();
  readonly items = input.required<readonly SectionIndexItem[]>();

  protected go(event: Event, id: string): void {
    const target = document.getElementById(id);
    if (!target) return;
    event.preventDefault();
    target.scrollIntoView({ behavior: 'smooth', block: 'start' });
    target.setAttribute('tabindex', '-1');
    target.focus({ preventScroll: true });
  }
}
