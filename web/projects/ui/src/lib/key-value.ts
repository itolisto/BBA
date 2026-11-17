import { ChangeDetectionStrategy, Component, input } from '@angular/core';

export interface KeyValueItem {
  readonly label: string;
  readonly value: string | null;
  /** Identifiers (account codes, NIT) in mono. */
  readonly mono?: boolean;
}

/** Read-only facts as a label/value grid (components.md); an empty value reads "—". */
@Component({
  selector: 'bba-key-value',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dl>
      @for (item of items(); track item.label) {
        <div class="pair">
          <dt class="text-caption">{{ item.label }}</dt>
          <dd [class.mono]="item.mono">{{ item.value || '—' }}</dd>
        </div>
      }
    </dl>
  `,
  styles: `
    dl {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
  `
})
export class KeyValueComponent {
  readonly items = input.required<readonly KeyValueItem[]>();
}
