import { ChangeDetectionStrategy, Component, ElementRef, afterRenderEffect, inject, input, output } from '@angular/core';
import { BannerComponent, ButtonComponent, TableComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import type { ConflictRow } from './record-conflict';

let nextId = 0;

/**
 * The conflict notice of a payroll dialog (GEN-9, GEN-11; dialogs.md, "Concurrency"): the banner that says another person saved, the
 * table of what moved and, for a record the person may keep as stored, "Usar lo guardado". It takes the focus each time `seq` changes,
 * so it is read out after a refused press.
 */
@Component({
  selector: 'bba-conflict-notice',
  imports: [BannerComponent, ButtonComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { tabindex: '-1', role: 'group', 'data-testid': 'conflict-notice', '[attr.aria-labelledby]': 'textId' },
  template: `
    <bba-banner [tone]="tone()">
      <span [id]="textId">{{ text() | translate: params() }}</span>
      @if (when(); as at) {
        <span class="when">{{ 'payroll.conflict.at' | translate: { at } }}</span>
      }
    </bba-banner>
    @if (rows().length > 0) {
      <bba-table [label]="'payroll.conflict.caption' | translate">
        <thead>
          <tr>
            <th scope="col">{{ 'payroll.conflict.field' | translate }}</th>
            <th scope="col">{{ firstHeader() | translate }}</th>
            <th scope="col">{{ secondHeader() | translate }}</th>
          </tr>
        </thead>
        <tbody>
          @for (row of rows(); track row.id) {
            <tr [attr.data-field]="row.id">
              <th scope="row">{{ row.label }}</th>
              <td>{{ row.first }}</td>
              <td>{{ row.second }}</td>
            </tr>
          }
        </tbody>
      </bba-table>
    }
    @if (canUseStored()) {
      <bba-button
        class="use"
        data-testid="use-stored"
        variant="text"
        [label]="'payroll.conflict.useStored' | translate"
        [disabled]="disabled()"
        (clicked)="use()"
      />
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin-block-end: var(--space-3);
    }
    .when {
      display: block;
    }
    th[scope='row'],
    td {
      overflow-wrap: anywhere;
      text-align: start;
      white-space: normal;
    }
    .use {
      align-self: flex-start;
    }
  `
})
export class ConflictNotice {
  /** The notice's number: a new one moves the focus here. */
  readonly seq = input.required<number>();
  readonly tone = input<'info' | 'warning'>('warning');
  /** A translation key. */
  readonly text = input.required<string>();
  readonly params = input<Record<string, unknown>>({});
  /** When the stored record was saved, already formatted; null when the read gives no time. */
  readonly when = input<string | null>(null);
  readonly rows = input<readonly ConflictRow[]>([]);
  readonly firstHeader = input('payroll.conflict.stored');
  readonly secondHeader = input('payroll.conflict.yours');
  readonly canUseStored = input(false);
  readonly disabled = input(false);
  readonly useStored = output<void>();

  protected readonly textId = `conflict-text-${++nextId}`;
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    afterRenderEffect(() => {
      this.seq();
      this.host.nativeElement.focus();
    });
  }

  /** The button goes with the notice, so the focus moves to the form it just filled. */
  protected use(): void {
    const form = this.host.nativeElement.parentElement;
    this.useStored.emit();
    form?.querySelector<HTMLElement>('input:not([disabled]), textarea:not([disabled]), mat-select')?.focus();
  }
}
