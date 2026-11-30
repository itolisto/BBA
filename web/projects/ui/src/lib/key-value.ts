import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { StatusTagComponent, type StatusTone } from './status-tag';

export interface KeyValueItem {
  readonly label: string;
  readonly value: string | null;
  /** Identifiers (account codes, NIT) in mono. */
  readonly mono?: boolean;
  /** A status tag beside the value (a row of the tone table, components.md), with its test id. */
  readonly tag?: { readonly tone: StatusTone; readonly label: string; readonly testId?: string };
}

/** Read-only facts as a label/value grid (components.md); an empty value reads "—"; a value may carry a status tag beside it. */
@Component({
  selector: 'bba-key-value',
  imports: [StatusTagComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dl>
      @for (item of items(); track item.label) {
        <div class="pair">
          <dt class="text-caption">{{ item.label }}</dt>
          <dd [class.mono]="item.mono">
            {{ item.value || '—' }}
            @if (item.tag; as tag) {
              <bba-status-tag [attr.data-testid]="tag.testId ?? null" [tone]="tag.tone" [label]="tag.label" />
            }
          </dd>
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
    dd bba-status-tag {
      margin-inline-start: var(--space-2);
    }
  `
})
export class KeyValueComponent {
  readonly items = input.required<readonly KeyValueItem[]>();
}
