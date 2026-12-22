import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { DteItemMapResponse, DteLineView, DteRowLinesResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MapDialog, type MapDialogData } from './map-dialog';
import { lineState, mapAction } from './map-rules';

export interface LinesDialogData {
  readonly batchId: string;
  readonly rowId: string;
  /** The DTE's series and number, for the title. */
  readonly dte: string;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: DteRowLinesResponse };

/**
 * "Detalle del XML y equivalencias" (UC-INT-011, V231's L22174): a row's lines from its XML with the supplier's description, quantity
 * and unit, amount, the company's item, "Unidades base por unidad del DTE" and the line's state ("Resuelta", or why not); a goods
 * line offers "Guardar equivalencia" ("Actualizar equivalencia" once it has one) to a holder of `dte_import.create` (UC-INT-012),
 * after which the lines are read again. Opened from a row with lines on the batch's page, for a reader with `product.read`.
 */
@Component({
  selector: 'bba-dte-lines-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    ButtonComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'integrations.lines.title' | translate: { dte: data.dte } }}</h2>
    <mat-dialog-content>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'integrations.lines.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).answer.items.length === 0) {
            <p class="text-secondary" data-testid="lines-empty">{{ 'integrations.lines.empty' | translate }}</p>
          } @else {
            <bba-table data-testid="dte-lines" [label]="'integrations.lines.title' | translate: { dte: data.dte }">
              <thead>
                <tr>
                  <th scope="col">{{ 'integrations.lines.description' | translate }}</th>
                  <th scope="col" class="num">{{ 'integrations.lines.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'integrations.lines.amount' | translate }}</th>
                  <th scope="col">{{ 'integrations.lines.item' | translate }}</th>
                  <th scope="col" class="num">{{ 'integrations.lines.factor' | translate }}</th>
                  <th scope="col">{{ 'integrations.lines.state' | translate }}</th>
                  @if (canMap) {
                    <th scope="col">
                      <span class="sr-only">{{ 'integrations.lines.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (line of $any(load()).answer.items; track line.lineNo) {
                  <tr data-testid="dte-line" [attr.data-line]="line.lineNo">
                    <th scope="row" class="description">{{ line.description }}</th>
                    <td class="num cell-nowrap">{{ quantity(line) }}</td>
                    <td class="num cell-nowrap">{{ money(line.total) }}</td>
                    <td data-testid="line-item">
                      @if (line.map; as map) {
                        <span class="mono">{{ map.product.code }}</span> {{ map.product.name }}
                      } @else {
                        —
                      }
                    </td>
                    <td class="num">{{ line.map?.factor ?? '—' }}</td>
                    <td data-testid="line-state">
                      <bba-status-tag [tone]="line.resolved ? 'success' : 'neutral'" [label]="stateText(line)" />
                    </td>
                    @if (canMap) {
                      <td class="cell-nowrap">
                        @if (action(line); as action) {
                          <bba-button
                            size="sm"
                            variant="outlined"
                            icon="link"
                            data-testid="line-map"
                            [disabled]="mapping.running()"
                            [label]="'integrations.lines.' + action | translate"
                            (clicked)="map(line)"
                          />
                        }
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'integrations.common.close' | translate" (clicked)="close()" />
    </mat-dialog-actions>
  `,
  styles: `
    .description {
      font-weight: var(--font-weight-regular);
      overflow-wrap: anywhere;
    }
  `
})
export class LinesDialog implements OnInit {
  protected readonly data = inject<LinesDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<LinesDialog, boolean>>(MatDialogRef);
  private readonly api = inject(IntApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  /** The lines' buttons wait while an equivalence is saved and the lines read again. */
  protected readonly mapping = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly canMap = this.session.can('dte_import.create');
  protected readonly load = signal<Load>({ state: 'loading' });
  private saved = false;

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listDteRowLines({ path: { id: this.data.batchId, rowId: this.data.rowId } }));
      this.load.set({ state: 'ready', answer });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected quantity(line: DteLineView): string {
    return line.unit ? `${formatQuantity(line.quantity)} ${line.unit}` : formatQuantity(line.quantity);
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected action(line: DteLineView): 'save' | 'update' | null {
    return mapAction(line);
  }

  protected stateText(line: DteLineView): string {
    const state = lineState(line);
    const key = `integrations.lines.states.${state}`;
    const text = this.translate.instant(key, { reason: this.reasonText(line) }) as string;
    return text === key ? state : text;
  }

  private reasonText(line: DteLineView): string {
    const reason = line.issue?.params?.['reason'];
    if (typeof reason !== 'string') return '';
    const key = `integrations.map.reason.${reason}`;
    const text = this.translate.instant(key) as string;
    return text === key ? reason : text;
  }

  /** UC-INT-012 from a line: the key is the row's NIT with the line's description and unit as the DTE gives them. */
  protected map(line: DteLineView): Promise<void> {
    return runFromTrigger(this.mapping, async () => {
      const load = this.load();
      if (load.state !== 'ready') return;
      const data: MapDialogData = {
        issuerNit: load.answer.issuerNit,
        description: line.description,
        unit: line.unit,
        current: line.map ? { version: line.map.version, productId: line.map.product.id, factor: line.map.factor } : null
      };
      const result = await firstValueFrom(
        this.dialog
          .open<MapDialog, MapDialogData, DteItemMapResponse | 'conflict' | undefined>(MapDialog, { ...dialogSize('md'), data })
          .afterClosed()
      );
      if (result === 'conflict') this.toast.error('integrations.map.conflict');
      else if (result) {
        this.saved = true;
        this.toast.success('integrations.map.saved');
      }
      if (result) await this.reload();
    });
  }

  protected close(): void {
    this.ref.close(this.saved);
  }
}
