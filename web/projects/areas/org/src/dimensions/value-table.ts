import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import type { DimensionValueResponse } from '@bba/api';
import { ButtonComponent, StatusTagComponent, TableComponent, formatCount } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type KindConfig, USAGE_LIMIT } from './kinds';

/**
 * The values of one kind as a table (UC-DIM-001 step 5): code, name, the kind's own field, the state and the usage ("1 000+" from
 * the API's bound), with the actions the user's permissions allow. Deleting is offered only while nothing uses the value
 * (BR-DIM-001); a region shows its branches instead of a usage. A row can be selected (the regions of "Regiones y sucursales").
 */
@Component({
  selector: 'bba-value-table',
  imports: [TableComponent, StatusTagComponent, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-table [label]="label()" [attr.data-testid]="'values-' + config().kind">
      <thead>
        <tr>
          <th scope="col" class="code">{{ 'org.dim.fields.code' | translate }}</th>
          <th scope="col">{{ 'org.dim.fields.name' | translate }}</th>
          @if (config().extra; as extra) {
            <th scope="col">{{ 'org.dim.fields.' + extra | translate }}</th>
          }
          @if (config().kind === 'branches') {
            <th scope="col" class="num">{{ 'org.dim.fields.establishment' | translate }}</th>
          }
          <th scope="col">{{ 'org.dim.fields.state' | translate }}</th>
          <th scope="col" class="num">
            {{ (config().kind === 'regions' ? 'org.dim.fields.branches' : 'org.dim.fields.usage') | translate }}
          </th>
          <th scope="col" class="actions-col">
            <span class="sr-only">{{ 'org.dim.fields.actions' | translate }}</span>
          </th>
        </tr>
      </thead>
      <tbody>
        @for (value of values(); track value.id) {
          <tr
            [attr.data-code]="value.code"
            [class.selected]="value.id === selected()"
            [attr.aria-current]="value.id === selected() ? 'true' : null"
          >
            <th scope="row" class="mono code">{{ value.code }}</th>
            <td>{{ value.name }}</td>
            @switch (config().extra) {
              @case ('owner') {
                <td>{{ value.owner ?? ('org.dim.notSet' | translate) }}</td>
              }
              @case ('legacyCode') {
                <td class="mono">{{ value.legacyCode ?? '—' }}</td>
              }
              @case ('department') {
                <td>{{ value.department ? ('org.dim.departments.' + value.department | translate) : '—' }}</td>
              }
            }
            @if (config().kind === 'branches') {
              <td class="num mono" data-testid="value-establishment">{{ value.establishmentCode ?? '—' }}</td>
            }
            <td>
              <bba-status-tag
                data-testid="value-state"
                [tone]="value.active ? 'success' : 'neutral'"
                [label]="(value.active ? 'org.dim.active' : 'org.dim.inactive') | translate"
              />
            </td>
            <td class="num mono" data-testid="value-usage">{{ usage(value) }}</td>
            <td class="actions-col">
              <div class="row-actions">
                @if (selectable()) {
                  <bba-button
                    size="sm"
                    variant="text"
                    icon="chevron_right"
                    data-testid="select"
                    [label]="'org.dim.showBranches' | translate"
                    (clicked)="select.emit(value)"
                  />
                }
                @if (canUpdate()) {
                  <bba-button
                    size="sm"
                    variant="text"
                    icon="edit"
                    data-testid="edit"
                    [label]="'org.dim.edit' | translate"
                    (clicked)="edit.emit(value)"
                  />
                  @if (value.active) {
                    <bba-button
                      size="sm"
                      variant="text"
                      tone="warn"
                      icon="block"
                      data-testid="deactivate"
                      [label]="'org.dim.deactivate' | translate"
                      [loading]="busy() === value.id"
                      (clicked)="toggle.emit(value)"
                    />
                  } @else {
                    <bba-button
                      size="sm"
                      variant="text"
                      icon="check_circle"
                      data-testid="reactivate"
                      [label]="'org.dim.reactivate' | translate"
                      [loading]="busy() === value.id"
                      (clicked)="toggle.emit(value)"
                    />
                  }
                }
                @if (canDelete() && unused(value)) {
                  <bba-button
                    size="sm"
                    variant="text"
                    tone="warn"
                    icon="close"
                    data-testid="delete"
                    [label]="'org.dim.delete' | translate"
                    (clicked)="remove.emit(value)"
                  />
                }
              </div>
            </td>
          </tr>
        }
      </tbody>
    </bba-table>
  `,
  styles: `
    .code {
      width: 6rem;
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-1);
    }
    tr.selected {
      background: var(--bg-selected);
    }
  `
})
export class ValueTable {
  private readonly translate = inject(TranslateService);

  readonly config = input.required<KindConfig>();
  readonly values = input.required<readonly DimensionValueResponse[]>();
  readonly label = input.required<string>();
  readonly canUpdate = input(false);
  readonly canDelete = input(false);
  readonly busy = input<string | null>(null);
  /** The regions' table: each row can be chosen to show its branches. */
  readonly selectable = input(false);
  readonly selected = input<string | null>(null);

  readonly edit = output<DimensionValueResponse>();
  readonly toggle = output<DimensionValueResponse>();
  readonly remove = output<DimensionValueResponse>();
  readonly select = output<DimensionValueResponse>();

  protected usage(value: DimensionValueResponse): string {
    if (this.config().kind === 'regions') return formatCount(value.branchCount ?? 0);
    const count = value.lineCount ?? 0;
    return count >= USAGE_LIMIT ? (this.translate.instant('org.dim.overLimit') as string) : formatCount(count);
  }

  protected unused(value: DimensionValueResponse): boolean {
    return this.config().kind === 'regions' ? (value.branchCount ?? 0) === 0 : (value.lineCount ?? 0) === 0;
  }
}
