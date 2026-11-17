import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * The three-zone layout of the chart of accounts and the dimensions (patterns.md, "Workspace"): `[rail]` (bba-filter-rail),
 * `[main]` (the tree) and `[record]` (the card of the selected node). Three columns from xl; narrower, the rail is a row above
 * the tree and the card, and below md the card follows the tree.
 */
@Component({
  selector: 'bba-workspace',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="rail"><ng-content select="[rail]" /></div>
    <div class="main"><ng-content select="[main]" /></div>
    <div class="record"><ng-content select="[record]" /></div>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(18rem, 24rem);
      grid-template-areas:
        'rail rail'
        'main record';
      gap: var(--space-4);
      align-items: start;
      @include bp.up(xl) {
        grid-template-columns: minmax(11rem, 14rem) minmax(0, 1fr) minmax(18rem, 24rem);
        grid-template-areas: 'rail main record';
      }
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
        grid-template-areas:
          'rail'
          'main'
          'record';
      }
    }
    .rail {
      grid-area: rail;
      min-width: 0;
    }
    .main {
      grid-area: main;
      min-width: 0;
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      box-shadow: var(--shadow-sm);
    }
    .record {
      grid-area: record;
      position: sticky;
      top: var(--space-4);
      @include bp.down(sm) {
        position: static;
      }
    }
  `
})
export class WorkspaceComponent {}
