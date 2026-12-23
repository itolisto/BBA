import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { MatDivider } from '@angular/material/divider';
import { MatIcon } from '@angular/material/icon';
import { MatButton } from '@angular/material/button';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import type { DimensionValueResponse } from '@bba/api';
import { ButtonComponent, InfoTipComponent, StatusTagComponent, TableComponent, formatCount } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type KindConfig, USAGE_LIMIT } from './kinds';

/**
 * The values of one kind as a table (UC-DIM-001 step 5): code, name, the kind's own field, the state and the usage ("1 000+" from
 * the API's bound), with the actions the user's permissions allow. Deleting is offered only while nothing uses the value
 * (BR-DIM-001); a region shows its branches instead of a usage. A row can be selected (the regions of "Regiones y sucursales").
 */
@Component({
  selector: 'bba-value-table',
  imports: [
    TableComponent,
    StatusTagComponent,
    ButtonComponent,
    InfoTipComponent,
    MatButton,
    MatIcon,
    MatMenu,
    MatMenuItem,
    MatMenuTrigger,
    MatDivider,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-table [label]="label()" [attr.data-testid]="'values-' + config().kind">
      <thead>
        <tr>
          <th scope="col" class="code">{{ 'org.dim.fields.code' | translate }}</th>
          <th scope="col">{{ 'org.dim.fields.name' | translate }}</th>
          @if (config().extra; as extra) {
            <th scope="col">
              {{ 'org.dim.fields.' + extra | translate }}
              @if (extra === 'legacyCode') {
                <bba-info-tip text="org.dim.tips.legacyCode" [topic]="'org.dim.fields.legacyCode' | translate" />
              }
            </th>
          }
          @if (config().kind === 'branches') {
            <th scope="col">{{ 'org.dim.fields.establishment' | translate }}</th>
          }
          <th scope="col">{{ 'org.dim.fields.state' | translate }}</th>
          <th scope="col" class="num">
            {{ (config().kind === 'regions' ? 'org.dim.fields.branches' : 'org.dim.fields.usage') | translate }}
            <bba-info-tip
              [text]="config().kind === 'regions' ? 'org.dim.tips.branches' : 'org.dim.tips.usage'"
              [topic]="(config().kind === 'regions' ? 'org.dim.fields.branches' : 'org.dim.fields.usage') | translate"
            />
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
              <td data-testid="value-establishment">{{ establishmentText(value) }}</td>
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
                    [disabled]="locked()"
                    (clicked)="edit.emit(value)"
                  />
                }
                @if (canUpdate() || (canDelete() && unused(value))) {
                  <button
                    type="button"
                    class="more"
                    data-testid="row-menu"
                    matButton="text"
                    [matMenuTriggerFor]="rowMenu"
                    [disabled]="locked() || busy() === value.id"
                    [attr.aria-label]="'org.dim.moreActions' | translate: { code: value.code, name: value.name }"
                  >
                    {{ 'org.dim.more' | translate }}
                    <mat-icon iconPositionEnd aria-hidden="true">expand_more</mat-icon>
                  </button>
                  <mat-menu #rowMenu="matMenu">
                    @if (canUpdate()) {
                      @if (value.active) {
                        <button type="button" mat-menu-item data-testid="deactivate" (click)="toggle.emit(value)">
                          <mat-icon aria-hidden="true">block</mat-icon>
                          <span>{{ 'org.dim.deactivate' | translate }}</span>
                        </button>
                      } @else {
                        <button type="button" mat-menu-item data-testid="reactivate" (click)="toggle.emit(value)">
                          <mat-icon aria-hidden="true">check_circle</mat-icon>
                          <span>{{ 'org.dim.reactivate' | translate }}</span>
                        </button>
                      }
                    }
                    @if (canDelete() && unused(value)) {
                      @if (canUpdate()) {
                        <mat-divider />
                      }
                      <button type="button" mat-menu-item class="danger" data-testid="delete" (click)="remove.emit(value)">
                        <mat-icon aria-hidden="true">close</mat-icon>
                        <span>{{ 'org.dim.delete' | translate }}</span>
                      </button>
                    }
                  </mat-menu>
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
      align-items: center;
      justify-content: flex-end;
      gap: var(--space-1);
    }
    // A destructive item of the row menu sits last, after a divider, in the danger colour (destructive-actions.md).
    .danger,
    .danger mat-icon {
      color: var(--danger);
    }
    // The chosen region: the tint and a bar at the row's start edge, so it is marked by more than colour (GAP-ORG-01).
    tr.selected {
      background: var(--bg-selected);
    }
    tr.selected > :first-child {
      box-shadow: inset 4px 0 0 var(--accent);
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
  /** A dialog of the page is saving or the list is being read again: the rows' actions wait (GEN-10). */
  readonly locked = input(false);
  /** The regions' table: each row can be chosen to show its branches. */
  /** The company's establishments' names by code, for the branches' column: "1 · Casa matriz" (GAP-ORG-04); the code alone while unknown. */
  readonly establishmentNames = input<Readonly<Record<string, string>>>({});
  readonly selectable = input(false);
  readonly selected = input<string | null>(null);

  readonly edit = output<DimensionValueResponse>();
  readonly toggle = output<DimensionValueResponse>();
  readonly remove = output<DimensionValueResponse>();
  readonly select = output<DimensionValueResponse>();

  protected establishmentText(value: DimensionValueResponse): string {
    const code = value.establishmentCode;
    if (code === null || code === undefined) return '—';
    const name = this.establishmentNames()[String(code)];
    return name ? `${code} · ${name}` : String(code);
  }

  protected usage(value: DimensionValueResponse): string {
    if (this.config().kind === 'regions') return formatCount(value.branchCount ?? 0);
    const count = value.lineCount ?? 0;
    return count >= USAGE_LIMIT ? (this.translate.instant('org.dim.overLimit') as string) : formatCount(count);
  }

  protected unused(value: DimensionValueResponse): boolean {
    return this.config().kind === 'regions' ? (value.branchCount ?? 0) === 0 : (value.lineCount ?? 0) === 0;
  }
}
