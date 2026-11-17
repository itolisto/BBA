import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { type TreeRow, TreeCellDirective, TreeTableComponent } from './tree-table';

@Component({
  imports: [TreeTableComponent, TreeCellDirective],
  template: `
    <bba-tree-table label="Cuentas" [rows]="rows()" [(selected)]="selected" (toggled)="toggled.push($event)">
      <ng-template bbaTreeCell let-row>{{ row.id }}</ng-template>
    </bba-tree-table>
  `
})
class Host {
  readonly rows = signal<TreeRow[]>([
    { id: 'a', level: 1, expandable: true, expanded: true },
    { id: 'a1', level: 2, expandable: false, expanded: false },
    { id: 'b', level: 1, expandable: true, expanded: false }
  ]);
  readonly selected = signal<string | null>('a1');
  readonly toggled: string[] = [];
}

describe('bba-tree-table', () => {
  function render() {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    const items = () => [...(fixture.nativeElement as HTMLElement).querySelectorAll<HTMLElement>('[role="treeitem"]')];
    const key = (id: string, name: string) => {
      items()
        .find((item) => item.dataset['id'] === id)!
        .dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true }));
      fixture.detectChanges();
    };
    return { fixture, items, key };
  }

  it('renders an ARIA tree with levels, expansion and the selection', () => {
    const { items } = render();
    expect(
      items().map((item) => [item.getAttribute('aria-level'), item.getAttribute('aria-expanded'), item.getAttribute('aria-selected')])
    ).toEqual([
      ['1', 'true', 'false'],
      ['2', null, 'true'],
      ['1', 'false', 'false']
    ]);
  });

  it('keeps one tab stop, on the selected row', () => {
    const { items } = render();
    expect(items().map((item) => item.tabIndex)).toEqual([-1, 0, -1]);
  });

  it('goes to the parent with Left and selects with Enter', () => {
    const { fixture, key, items } = render();
    key('a1', 'ArrowLeft');
    expect(items().map((item) => item.tabIndex)).toEqual([0, -1, -1]);
    key('a', 'Enter');
    expect(fixture.componentInstance.selected()).toBe('a');
  });

  it('collapses with Left on an expanded row and expands with Right on a collapsed one', () => {
    const { fixture, key } = render();
    key('a1', 'ArrowLeft');
    key('a', 'ArrowLeft');
    // The host did not collapse `a`, so `a1` is still between `a` and `b`.
    key('a', 'ArrowDown');
    key('a1', 'ArrowDown');
    key('b', 'ArrowRight');
    expect(fixture.componentInstance.toggled).toEqual(['a', 'b']);
  });
});
