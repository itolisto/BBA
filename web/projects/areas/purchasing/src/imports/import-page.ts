import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { DucaResponse, ImportAdvanceResponse, ImportFileResponse, ImportRubroResponse } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError, ActionLock } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ConfirmDialogService,
  dialogSize,
  ErrorStateComponent,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type TabLink,
  TabsComponent,
  ToastService
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  DUCA_TONE,
  IMPORT_REASON_LENGTH,
  IMPORT_TONE,
  MERCHANDISE,
  type ImportRubro,
  ducaVoidOf,
  importActionsOf,
  importCloseOf,
  importViewOf,
  mayTick,
  oneLine,
  reviewedAfterTick,
  rubroTotal
} from '../import-rules';
import { AdvanceAttachDialog, type AdvanceAttachDialogData } from './advance-attach-dialog';
import { DucaDialog, type DucaDialogData } from './duca-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; file: ImportFileResponse };

/**
 * An import file's page (UC-PUR-021; slice 16c), in three tabs (`?vista=`): "Datos" (the file, its lines, its DUCA and its advances),
 * "Costos por rubro" (the merchandise and the seven costs with what the live documents bill in dollars and in quetzales, and the
 * "revisado" tick of a cost with no document) and "Documentos" (the file's supplier invoices). While `ABIERTO`: "Editar" the
 * arrival, the shipment and (empty) the lines (UC-PUR-023), "Cancelar expediente" with a reason when empty (UC-PUR-030), "Registrar
 * DUCA" (UC-PUR-024) and "Anular DUCA" (UC-PUR-025, by another person than who recorded it), "Asociar anticipo" and "Desasociar"
 * (UC-PUR-031, UC-PUR-026) and "Registrar documento". The API decides each again; a refusal is said in its dialog and the page reads
 * the file again. The close (CIERRE_SOLICITADO, CERRADO) is slice 16d's: those files show read only.
 */
@Component({
  selector: 'bba-import-page',
  imports: [
    NgTemplateOutlet,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    TableComponent,
    TabsComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.imports.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.imports.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (file(); as f) {
          <bba-page-header
            [back]="backTo"
            [title]="f.number"
            [subtitle]="'purchasing.imports.page.subtitle' | translate: { supplier: f.supplierName, date: date(f.fileDate) }"
          >
            <div meta>
              <bba-status-tag data-testid="import-status" [tone]="tone()" [label]="statusLabel(f.status)" />
            </div>
          </bba-page-header>

          @if (f.status === 'CANCELADO') {
            <bba-banner tone="info" data-testid="cancelled-note">{{
              'purchasing.imports.page.cancelled' | translate: { date: instant(f.cancelledAt ?? ''), reason: f.cancelReason ?? '' }
            }}</bba-banner>
          }
          @if (f.status === 'CIERRE_SOLICITADO') {
            <bba-banner tone="info" data-testid="closing-note">{{ 'purchasing.imports.page.closing' | translate }}</bba-banner>
          }
          @if (f.status === 'CERRADO') {
            <bba-banner tone="success" data-testid="closed-note">{{
              'purchasing.imports.page.closed' | translate: { date: date(f.closedOn ?? '') }
            }}</bba-banner>
          }
          @if (f.status === 'ABIERTO' && !f.duca) {
            <bba-banner tone="info" data-testid="no-duca-note">{{ 'purchasing.imports.page.noDuca' | translate }}</bba-banner>
          }

          @if (
            actions().edit ||
            actions().cancel ||
            actions().recordDuca ||
            actions().attach ||
            actions().document ||
            closing().request ||
            closing().decide ||
            closing().barred
          ) {
            <div class="actions" data-testid="import-actions">
              @if (closing().request) {
                <bba-button
                  variant="filled"
                  icon="lock"
                  data-testid="request-close"
                  [label]="'purchasing.imports.page.requestClose' | translate"
                  [disabled]="acting.running()"
                  (clicked)="requestClose(f)"
                />
              }
              @if (closing().decide) {
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="approve-close"
                  [label]="'purchasing.imports.page.approveClose' | translate"
                  [disabled]="acting.running()"
                  (clicked)="approveClose(f)"
                />
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="reject-close"
                  [label]="'purchasing.imports.page.rejectClose' | translate"
                  [disabled]="acting.running()"
                  (clicked)="rejectClose(f)"
                />
              }
              @if (closing().barred) {
                <bba-reason data-testid="close-barred" [text]="'purchasing.imports.page.closeBarred'" />
              }
              @if (actions().recordDuca) {
                <bba-button
                  variant="filled"
                  icon="receipt_long"
                  data-testid="record-duca"
                  [label]="'purchasing.imports.page.recordDuca' | translate"
                  [disabled]="acting.running()"
                  (clicked)="recordDuca(f)"
                />
              }
              @if (actions().document) {
                <bba-button
                  variant="outlined"
                  icon="receipt_long"
                  data-testid="record-document"
                  [label]="'purchasing.imports.page.recordDocument' | translate"
                  (clicked)="recordDocument(f)"
                />
              }
              @if (actions().attach) {
                <bba-button
                  variant="outlined"
                  icon="link"
                  data-testid="attach-advance"
                  [label]="'purchasing.imports.page.attach' | translate"
                  [disabled]="acting.running()"
                  (clicked)="attach(f)"
                />
              }
              @if (actions().edit) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit-import"
                  [label]="'purchasing.imports.page.edit' | translate"
                  (clicked)="edit(f)"
                />
              }
              @if (actions().cancel) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="cancel-import"
                  [label]="'purchasing.imports.page.cancel' | translate"
                  [disabled]="acting.running()"
                  (clicked)="cancelFile(f)"
                />
              }
            </div>
          }

          <bba-tabs [label]="'purchasing.imports.page.tabs' | translate" [tabs]="tabs()">
            @switch (view()) {
              @case ('datos') {
                <div class="sections">
                  <bba-card [heading]="'purchasing.imports.page.data' | translate">
                    <bba-key-value data-testid="import-data" [items]="data()" />
                  </bba-card>
                  <bba-card [heading]="'purchasing.imports.page.duca' | translate">
                    @if (f.duca; as d) {
                      <bba-key-value data-testid="duca-data" [items]="ducaData(d)" />
                      @if (d.status === 'CONTABILIZADA' && canPaySat) {
                        <div class="duca-actions">
                          @if (d.payment; as paid) {
                            <a
                              class="link"
                              data-testid="duca-payment"
                              [routerLink]="['/compras/pagos-sat', paid.id]"
                              [state]="origin.from()"
                              >{{ 'purchasing.imports.page.ducaPayment' | translate: { payment: paid.number } }}</a
                            >
                          } @else {
                            <a
                              class="link"
                              data-testid="pay-duca"
                              [routerLink]="['/compras/pagos-sat/nuevo']"
                              [queryParams]="{ duca: d.id }"
                              [state]="origin.from()"
                              >{{ 'purchasing.imports.page.payDuca' | translate }}</a
                            >
                          }
                        </div>
                      }
                      @if (voidState(f, d); as v) {
                        @if (v.show) {
                          <div class="duca-actions">
                            <bba-button
                              variant="outlined"
                              tone="warn"
                              icon="undo"
                              data-testid="void-duca"
                              [label]="'purchasing.imports.page.voidDuca' | translate"
                              [disabled]="acting.running() || v.barred"
                              (clicked)="voidDuca(f, d)"
                            />
                            @if (v.paid) {
                              <p class="text-secondary text-caption" data-testid="void-paid">
                                {{ 'purchasing.imports.page.voidPaid' | translate: { payment: d.payment?.number } }}
                              </p>
                            } @else if (v.barred) {
                              <bba-reason data-testid="void-barred" [text]="'purchasing.imports.page.voidBarred'" />
                            }
                          </div>
                        }
                      }
                    } @else {
                      <p class="text-secondary none" data-testid="no-duca">{{ 'purchasing.imports.page.noDucaCard' | translate }}</p>
                    }
                    @if (annulled().length > 0) {
                      <h3 class="subheading">{{ 'purchasing.imports.page.ducaHistory' | translate }}</h3>
                      <bba-table data-testid="duca-history" [label]="'purchasing.imports.page.ducaHistory' | translate">
                        <thead>
                          <tr>
                            <th scope="col">{{ 'purchasing.imports.duca.number' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'purchasing.imports.duca.date' | translate }}</th>
                            <th scope="col">{{ 'purchasing.imports.duca.status' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'purchasing.imports.duca.voidReason' | translate }}</th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (d of annulled(); track d.id) {
                            <tr [attr.data-number]="d.ducaNumber">
                              <th scope="row" class="cell-nowrap mono">{{ d.ducaNumber }}</th>
                              <td class="cell-nowrap hide-xs">{{ date(d.ducaDate) }}</td>
                              <td>
                                <bba-status-tag [tone]="ducaTone(d)" [label]="ducaStatusLabel(d.status)" />
                              </td>
                              <td class="hide-xs">{{ d.voidReason }}</td>
                            </tr>
                          }
                        </tbody>
                      </bba-table>
                    }
                  </bba-card>
                </div>

                <bba-card [heading]="'purchasing.imports.lines' | translate">
                  <bba-table data-testid="import-lines" [label]="'purchasing.imports.lines' | translate">
                    <thead>
                      <tr>
                        <th scope="col" class="num">{{ 'purchasing.imports.line.no' | translate }}</th>
                        <th scope="col">{{ 'purchasing.imports.line.product' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.imports.line.quantity' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.imports.line.amountUsd' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (line of f.lines; track line.lineNo) {
                        <tr [attr.data-line]="line.lineNo">
                          <td class="num">{{ line.lineNo }}</td>
                          <th scope="row">
                            <span class="mono">{{ line.productCode }}</span>
                            <span class="block text-secondary">{{ line.productName }}</span>
                          </th>
                          <td class="num cell-nowrap">{{ quantity(line.quantity) }}</td>
                          <td class="num cell-nowrap">US$ {{ money(line.amountUsd) }}</td>
                        </tr>
                      }
                    </tbody>
                    <tfoot>
                      <tr class="totals">
                        <th scope="row" colspan="3">{{ 'purchasing.imports.totalUsd' | translate }}</th>
                        <td class="num cell-nowrap" data-testid="import-total">US$ {{ money(f.totalUsd) }}</td>
                      </tr>
                    </tfoot>
                  </bba-table>
                </bba-card>

                <bba-card [heading]="'purchasing.imports.page.advances' | translate">
                  @if (f.advances.length === 0) {
                    <p class="text-secondary none" data-testid="no-advances">{{ 'purchasing.imports.page.noAdvances' | translate }}</p>
                  } @else {
                    <bba-table data-testid="import-advances" [label]="'purchasing.imports.page.advances' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'purchasing.imports.advance.number' | translate }}</th>
                          <th scope="col" class="num">{{ 'purchasing.imports.advance.amount' | translate }}</th>
                          <th scope="col" class="num hide-xs">{{ 'purchasing.imports.advance.balance' | translate }}</th>
                          <th scope="col" class="num hide-xs">{{ 'purchasing.imports.advance.applied' | translate }}</th>
                          <th scope="col" class="hide-xs">{{ 'purchasing.imports.advance.attachedAt' | translate }}</th>
                          <th scope="col">{{ 'purchasing.imports.advance.state' | translate }}</th>
                          <th scope="col" class="actions">
                            <span class="sr-only">{{ 'purchasing.imports.page.actions' | translate }}</span>
                          </th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (a of f.advances; track a.advanceId + a.attachedAt) {
                          <tr [attr.data-number]="a.number">
                            <th scope="row" class="cell-nowrap">
                              @if (canAdvances) {
                                <a
                                  class="mono link"
                                  data-testid="advance-link"
                                  [routerLink]="['/compras/anticipos', a.advanceId]"
                                  [state]="origin.from()"
                                  >{{ a.number }}</a
                                >
                              } @else {
                                <span class="mono">{{ a.number }}</span>
                              }
                            </th>
                            <td class="num cell-nowrap">Q {{ money(a.amount) }}</td>
                            <td class="num cell-nowrap hide-xs">Q {{ money(a.balance) }}</td>
                            <td class="num cell-nowrap hide-xs" data-testid="advance-applied">Q {{ money(a.applied) }}</td>
                            <td class="cell-nowrap hide-xs">{{ instant(a.attachedAt) }}</td>
                            <td>
                              @if (a.detachedAt) {
                                <span class="text-secondary" data-testid="advance-detached">{{
                                  'purchasing.imports.advance.detached'
                                    | translate: { date: instant(a.detachedAt), reason: a.detachedReason ?? '' }
                                }}</span>
                              } @else {
                                <bba-status-tag tone="success" [label]="'purchasing.imports.advance.attached' | translate" />
                              }
                            </td>
                            <td class="actions">
                              @if (actions().detach && !a.detachedAt) {
                                <bba-button
                                  variant="text"
                                  icon="link_off"
                                  data-testid="detach-advance"
                                  [label]="'purchasing.imports.page.detach' | translate"
                                  [disabled]="acting.running()"
                                  (clicked)="detach(f, a)"
                                />
                              }
                            </td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  }
                </bba-card>
              }
              @case ('costos') {
                <bba-card [heading]="'purchasing.imports.page.costs' | translate">
                  <p class="text-secondary hint">{{ 'purchasing.imports.page.costsHint' | translate }}</p>
                  <bba-table data-testid="import-rubros" [label]="'purchasing.imports.page.costs' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'purchasing.imports.rubro.name' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.imports.rubro.documents' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.imports.rubro.amountUsd' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.imports.rubro.amountGtq' | translate }}</th>
                        <th scope="col">{{ 'purchasing.imports.rubro.reviewed' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (r of f.rubros; track r.rubro) {
                        <tr [attr.data-rubro]="r.rubro">
                          <th scope="row">{{ rubroLabel(r.rubro) }}</th>
                          <td class="num" data-testid="rubro-documents">{{ r.documents }}</td>
                          <td class="num cell-nowrap" data-testid="rubro-usd">US$ {{ money(r.amountUsd) }}</td>
                          <td class="num cell-nowrap" data-testid="rubro-gtq">Q {{ money(r.amountGtq) }}</td>
                          <td>
                            @if (isCost(r)) {
                              <bba-checkbox
                                data-testid="rubro-reviewed"
                                [label]="'purchasing.imports.rubro.reviewedFor' | translate: { rubro: rubroLabel(r.rubro) }"
                                [labelHidden]="true"
                                [checked]="r.reviewed || r.documents > 0"
                                [disabled]="!canTick(r) || ticking() || acting.running()"
                                (checkedChange)="tick(f, r, $event)"
                              />
                              @if (r.documents > 0) {
                                <span class="text-secondary text-caption">{{ 'purchasing.imports.rubro.byDocument' | translate }}</span>
                              }
                            } @else {
                              <span class="text-secondary">—</span>
                            }
                          </td>
                        </tr>
                      }
                    </tbody>
                    <tfoot>
                      <tr class="totals">
                        <th scope="row">{{ 'purchasing.imports.rubro.total' | translate }}</th>
                        <td class="num"></td>
                        <td class="num cell-nowrap" data-testid="rubros-total-usd">US$ {{ money(totalOf(f, 'amountUsd')) }}</td>
                        <td class="num cell-nowrap" data-testid="rubros-total-gtq">Q {{ money(totalOf(f, 'amountGtq')) }}</td>
                        <td></td>
                      </tr>
                    </tfoot>
                  </bba-table>
                </bba-card>
              }
              @case ('control') {
                @if (f.control; as c) {
                  <bba-card [heading]="'purchasing.imports.control.checks' | translate">
                    <bba-table data-testid="import-checks" [label]="'purchasing.imports.control.checks' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'purchasing.imports.control.check' | translate }}</th>
                          <th scope="col">{{ 'purchasing.imports.control.result' | translate }}</th>
                          <th scope="col">{{ 'purchasing.imports.control.detail' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (check of c.checks; track check.code) {
                          <tr [attr.data-check]="check.code">
                            <th scope="row">{{ label('imports.control.codes.' + check.code, check.code) }}</th>
                            <td>
                              <bba-status-tag
                                data-testid="check-result"
                                [tone]="check.passed ? 'success' : 'danger'"
                                [label]="
                                  (check.passed ? 'purchasing.imports.control.passed' : 'purchasing.imports.control.failed') | translate
                                "
                              />
                            </td>
                            <td class="text-secondary">{{ check.detail.join(', ') }}</td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  </bba-card>
                  <bba-card [heading]="'purchasing.imports.control.allocation' | translate">
                    <p class="text-secondary hint">
                      {{
                        'purchasing.imports.control.allocationHint'
                          | translate: { merchandise: money(c.merchandiseGtq), costs: money(c.costsGtq), date: date(c.closeDate) }
                      }}
                    </p>
                    <ng-container *ngTemplateOutlet="allocation; context: { $implicit: c.allocation }" />
                  </bba-card>
                } @else {
                  @if (f.status === 'CERRADO') {
                    <bba-card [heading]="'purchasing.imports.control.allocation' | translate">
                      <ng-container *ngTemplateOutlet="allocation; context: { $implicit: closedAllocation(f) }" />
                      @if (f.closeEntryId && canJournal) {
                        <p class="hint">
                          <a
                            class="link"
                            data-testid="close-entry-link"
                            [routerLink]="['/contabilidad/partidas', f.closeEntryId]"
                            [state]="origin.from()"
                            >{{ 'purchasing.imports.control.entry' | translate }}</a
                          >
                        </p>
                      }
                    </bba-card>
                  } @else {
                    <p class="text-secondary none" data-testid="no-control">{{ 'purchasing.imports.control.none' | translate }}</p>
                  }
                }
              }
              @default {
                <bba-card [heading]="'purchasing.imports.page.documents' | translate">
                  @if (f.documents.length === 0) {
                    <p class="text-secondary none" data-testid="no-documents">{{ 'purchasing.imports.page.noDocuments' | translate }}</p>
                  } @else {
                    <bba-table data-testid="import-documents" [label]="'purchasing.imports.page.documents' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'purchasing.invoice.number' | translate }}</th>
                          <th scope="col" class="hide-xs">{{ 'purchasing.invoice.date' | translate }}</th>
                          <th scope="col" class="num">{{ 'purchasing.imports.document.totalGtq' | translate }}</th>
                          <th scope="col">{{ 'purchasing.invoice.status' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (d of f.documents; track d.invoiceId) {
                          <tr [attr.data-number]="d.number">
                            <th scope="row" class="cell-nowrap">
                              @if (canInvoices) {
                                <a
                                  class="mono link"
                                  data-testid="document-link"
                                  [routerLink]="['/compras/facturas', d.invoiceId]"
                                  [state]="origin.from()"
                                  >{{ d.number }}</a
                                >
                              } @else {
                                <span class="mono">{{ d.number }}</span>
                              }
                            </th>
                            <td class="cell-nowrap hide-xs">{{ date(d.invoiceDate) }}</td>
                            <td class="num cell-nowrap">Q {{ money(d.total) }}</td>
                            <td>
                              <bba-status-tag
                                [tone]="d.status === 'CONTABILIZADA' ? 'success' : 'neutral'"
                                [label]="label('invoiceStatus.' + d.status, d.status)"
                              />
                            </td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  }
                </bba-card>
              }
            }
          </bba-tabs>

          <ng-template #allocation let-rows>
            <bba-table data-testid="import-allocation" [label]="'purchasing.imports.control.allocation' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'purchasing.imports.line.no' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.imports.control.base' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.imports.control.allocated' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.imports.control.landed' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of rows; track row.lineNo) {
                  <tr [attr.data-line]="row.lineNo">
                    <td class="num">{{ row.lineNo }}</td>
                    <td class="num cell-nowrap">Q {{ money(row.baseGtq) }}</td>
                    <td class="num cell-nowrap">Q {{ money(row.allocated) }}</td>
                    <td class="num cell-nowrap" data-testid="landed">Q {{ money(row.landedTotal) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </ng-template>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.imports.page.trail' | translate: { created: instant(f.createdAt), updated: instant(f.updatedAt) } }}
          </p>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    td.actions {
      justify-content: flex-end;
    }
    .trail,
    .none,
    .hint {
      margin: 0;
    }
    .hint {
      margin-bottom: var(--space-3);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .duca-actions {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-2);
      margin-top: var(--space-3);
    }
    .duca-actions p {
      margin: 0;
    }
    .subheading {
      margin: var(--space-4) 0 var(--space-2);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .block {
      display: block;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
      font-variant-numeric: tabular-nums;
    }
  `
})
export class ImportPage {
  readonly id = input.required<string>();
  readonly vista = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/importaciones',
    label: this.translate.instant('purchasing.imports.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);

  protected readonly canAdvances = this.session.can('advance.read');
  protected readonly canPaySat = this.session.can('payment.prepare');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly canJournal = this.session.can('journal.read');
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ticking = signal(false);
  protected readonly view = computed(() => importViewOf(this.vista()));
  protected readonly file = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.file : null;
  });
  protected readonly tone = computed(() => {
    const f = this.file();
    return f ? (IMPORT_TONE[f.status] ?? 'neutral') : 'neutral';
  });
  protected readonly actions = computed(() => importActionsOf(this.file()!, (permission) => this.session.can(permission)));
  protected readonly closing = computed(() =>
    importCloseOf(this.file()!, this.session.me()?.user.id ?? null, (permission) => this.session.can(permission))
  );
  protected readonly annulled = computed(() => (this.file()?.ducas ?? []).filter((duca) => duca.status === 'ANULADA'));
  protected readonly tabs = computed<TabLink[]>(() => {
    const route = `/compras/importaciones/${this.id()}`;
    const view = this.view();
    const tab = (id: 'datos' | 'costos' | 'documentos' | 'control', key: string): TabLink => ({
      id,
      label: this.t(key),
      route,
      queryParams: { vista: id === 'datos' ? null : id },
      active: view === id
    });
    return [
      tab('datos', 'imports.page.tabData'),
      tab('costos', 'imports.page.tabCosts'),
      tab('documentos', 'imports.page.tabDocuments'),
      tab('control', 'imports.page.tabControl')
    ];
  });
  protected readonly data = computed<KeyValueItem[]>(() => {
    const f = this.file()!;
    return [
      { label: this.t('imports.supplier'), value: `${f.supplierCode} ${f.supplierName}` },
      { label: this.t('imports.branch'), value: f.branchCode },
      { label: this.t('imports.fileDate'), value: formatDate(f.fileDate) },
      { label: this.t('imports.eta'), value: f.eta ? formatDate(f.eta) : null },
      { label: this.t('imports.shipmentRef'), value: f.shipmentRef ?? null, mono: true },
      { label: this.t('imports.currency'), value: f.currency },
      { label: this.t('imports.rate'), value: f.rate ?? null, mono: true },
      { label: this.t('imports.totalUsd'), value: `US$ ${formatMoney(f.totalUsd)}` }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected ducaData(duca: DucaResponse): KeyValueItem[] {
    return [
      { label: this.t('imports.duca.number'), value: duca.ducaNumber, mono: true },
      { label: this.t('imports.duca.date'), value: formatDate(duca.ducaDate) },
      { label: this.t('imports.duca.rate'), value: `${duca.rate} (${formatDate(duca.rateDate)})`, mono: true },
      { label: this.t('imports.duca.dai'), value: `Q ${formatMoney(duca.dai)}` },
      { label: this.t('imports.duca.iva'), value: `Q ${formatMoney(duca.iva)}` },
      {
        label: this.t('imports.duca.status'),
        value: null,
        tag: { tone: DUCA_TONE[duca.status] ?? 'neutral', label: this.ducaStatusLabel(duca.status), testId: 'duca-status' }
      }
    ];
  }

  protected voidState(file: ImportFileResponse, duca: DucaResponse) {
    return ducaVoidOf(file, duca, this.session.me()?.user.id ?? null, (permission) => this.session.can(permission));
  }

  protected ducaTone(duca: DucaResponse) {
    return DUCA_TONE[duca.status] ?? 'neutral';
  }

  protected ducaStatusLabel(status: string): string {
    return this.label(`imports.ducaStatus.${status}`, status);
  }

  protected statusLabel(status: string): string {
    return this.label(`imports.states.${status}`, status);
  }

  protected rubroLabel(rubro: string): string {
    return this.label(`rubro.${rubro}`, rubro);
  }

  protected isCost(rubro: ImportRubroResponse): boolean {
    return rubro.rubro !== MERCHANDISE;
  }

  protected canTick(rubro: ImportRubroResponse): boolean {
    return mayTick(rubro, this.actions());
  }

  protected totalOf(file: ImportFileResponse, field: 'amountUsd' | 'amountGtq'): number {
    return rubroTotal(file.rubros, field);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected edit(file: ImportFileResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/importaciones', file.id, 'editar']));
  }

  /** The import document of this file: the form with the file chosen (UC-PAY-003 as revised, slice 16c). */
  protected recordDocument(file: ImportFileResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/importaciones/documento'], { queryParams: { expediente: file.id } }));
  }

  /** UC-PUR-024: the DUCA's dialog; the page then reads the file (its rate, its rubros). */
  protected recordDuca(file: ImportFileResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open<DucaDialog, DucaDialogData, DucaResponse>(DucaDialog, { ...dialogSize('md'), data: { file } });
      const saved = await firstValueFrom(ref.afterClosed());
      if (saved) this.toast.success('purchasing.imports.done.ducaRecorded', { number: saved.ducaNumber });
      await this.reload();
    });
  }

  /** UC-PUR-031: the advance's dialog; the file it answers with replaces the page's. */
  protected attach(file: ImportFileResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open<AdvanceAttachDialog, AdvanceAttachDialogData, ImportFileResponse>(AdvanceAttachDialog, {
        ...dialogSize('md'),
        data: { file }
      });
      const saved = await firstValueFrom(ref.afterClosed());
      if (saved) {
        this.toast.success('purchasing.imports.done.attached', { number: saved.number });
        this.load.set({ state: 'ready', file: saved });
        return;
      }
      await this.reload();
    });
  }

  /** UC-PUR-026: "Desasociar" with a reason, the file's version as `If-Match`; a refusal stays in the dialog. */
  protected async detach(file: ImportFileResponse, advance: ImportAdvanceResponse): Promise<void> {
    let saved: ImportFileResponse | null = null;
    // write-lock-ignore: the action answers the file and the page shows it in the same turn the dialog closes
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.imports.page.confirm.detach.title',
        message: 'purchasing.imports.page.confirm.detach.message',
        warning: 'purchasing.imports.page.confirm.detach.warning',
        params: { advance: advance.number, file: file.number, balance: formatMoney(advance.balance) },
        tone: 'warn',
        confirmLabel: 'purchasing.imports.page.confirm.detach.confirm',
        icon: 'link_off',
        reason: { label: 'purchasing.imports.page.confirm.detach.reason', maxLength: IMPORT_REASON_LENGTH, singleLine: true },
        action: async (reason) => {
          saved = await firstValueFrom(
            this.api.detachImportAdvance(
              { path: { id: file.id, advanceId: advance.advanceId }, header: { 'If-Match': `"${file.version}"` } },
              { reason: oneLine(reason) }
            )
          );
        }
      })
    );
    if (confirmed && saved) {
      this.toast.success('purchasing.imports.done.detached', { number: advance.number });
      this.load.set({ state: 'ready', file: saved });
      return;
    }
    await this.reload();
  }

  /** UC-PUR-030: "Cancelar expediente" with a reason; the file's version is the `If-Match`. */
  protected async cancelFile(file: ImportFileResponse): Promise<void> {
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.imports.page.confirm.cancel.title',
        message: 'purchasing.imports.page.confirm.cancel.message',
        warning: 'purchasing.imports.page.confirm.cancel.warning',
        params: { number: file.number, supplier: file.supplierName },
        tone: 'warn',
        confirmLabel: 'purchasing.imports.page.confirm.cancel.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.imports.page.confirm.cancel.reason', maxLength: IMPORT_REASON_LENGTH, singleLine: true },
        action: async (reason) => {
          await firstValueFrom(
            this.api.cancelImportFile({ path: { id: file.id }, header: { 'If-Match': `"${file.version}"` } }, { reason: oneLine(reason) })
          );
        },
        refresh: () => this.reload()
      })
    );
    if (confirmed) this.toast.success('purchasing.imports.done.cancelled', { number: file.number });
    else await this.reload();
  }

  /** What the close entered per line, from the closed file's own lines (UC-PUR-028). */
  protected closedAllocation(file: ImportFileResponse) {
    return file.lines.map((line) => ({
      lineNo: line.lineNo,
      baseGtq: line.baseGtq ?? 0,
      allocated: line.allocated ?? 0,
      landedTotal: line.landedTotal ?? 0
    }));
  }

  /** UC-PUR-027: "Solicitar cierre"; the checks failing are said in the control tab, the page reads the file again. */
  protected async requestClose(file: ImportFileResponse): Promise<void> {
    await this.closeStep(file, 'close');
  }

  /** UC-PUR-028: "Aprobar cierre" by another person; the entry and the stock entry follow. */
  protected async approveClose(file: ImportFileResponse): Promise<void> {
    await this.closeStep(file, 'approve');
  }

  /** UC-PUR-029: "Rechazar cierre" with a reason; the file goes back to open. */
  protected async rejectClose(file: ImportFileResponse): Promise<void> {
    await this.closeStep(file, 'reject');
  }

  private async closeStep(file: ImportFileResponse, step: 'close' | 'approve' | 'reject'): Promise<void> {
    const header = { 'If-Match': `"${file.version}"` };
    const key = step === 'close' ? 'requestClose' : step === 'approve' ? 'approveClose' : 'rejectClose';
    const done = step === 'close' ? 'closeRequested' : step === 'approve' ? 'closed' : 'closeRejected';
    const reject = step === 'reject';
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `purchasing.imports.page.confirm.${key}.title`,
        message: `purchasing.imports.page.confirm.${key}.message`,
        warning: `purchasing.imports.page.confirm.${key}.warning`,
        params: { number: file.number, supplier: file.supplierName },
        tone: reject ? 'warn' : 'default',
        confirmLabel: `purchasing.imports.page.confirm.${key}.confirm`,
        icon: reject ? 'block' : 'lock',
        ...(reject
          ? { reason: { label: `purchasing.imports.page.confirm.${key}.reason`, maxLength: IMPORT_REASON_LENGTH, singleLine: true } }
          : {}),
        action: async (reason) => {
          const path = { id: file.id };
          if (step === 'close') await firstValueFrom(this.api.requestImportClose({ path, header }));
          else if (step === 'approve') await firstValueFrom(this.api.approveImportClose({ path, header }));
          else await firstValueFrom(this.api.rejectImportClose({ path, header }, { reason: oneLine(reason) }));
        },
        refresh: () => this.reload()
      })
    );
    if (confirmed) this.toast.success(`purchasing.imports.done.${done}`, { number: file.number });
    else await this.reload();
  }

  /** UC-PUR-025: "Anular DUCA" with a reason, the DUCA's version as `If-Match`; the recorder is refused by the API too (BR-APR-007). */
  protected async voidDuca(file: ImportFileResponse, duca: DucaResponse): Promise<void> {
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.imports.page.confirm.voidDuca.title',
        message: 'purchasing.imports.page.confirm.voidDuca.message',
        warning: 'purchasing.imports.page.confirm.voidDuca.warning',
        params: { duca: duca.ducaNumber, file: file.number },
        tone: 'warn',
        confirmLabel: 'purchasing.imports.page.confirm.voidDuca.confirm',
        icon: 'undo',
        reason: { label: 'purchasing.imports.page.confirm.voidDuca.reason', maxLength: IMPORT_REASON_LENGTH, singleLine: true },
        action: async (reason) => {
          await firstValueFrom(
            this.api.voidImportDuca({ path: { id: duca.id }, header: { 'If-Match': `"${duca.version}"` } }, { reason: oneLine(reason) })
          );
        },
        refresh: () => this.reload()
      })
    );
    if (confirmed) this.toast.success('purchasing.imports.done.ducaVoided', { number: duca.ducaNumber });
    else await this.reload();
  }

  /**
   * UC-PUR-023: a cost rubro ticked reviewed with no document. `rubrosReviewed` replaces the set, so the patch carries every cost
   * ticked after the click and nothing else (never the lines); a refusal reads the file again.
   */
  protected async tick(file: ImportFileResponse, rubro: ImportRubroResponse, on: boolean): Promise<void> {
    if (this.ticking() || this.acting.running()) return;
    this.ticking.set(true);
    try {
      const saved = await firstValueFrom(
        this.api.updateImportFile(
          { path: { id: file.id }, header: { 'If-Match': `"${file.version}"` } },
          { rubrosReviewed: reviewedAfterTick(file.rubros, rubro.rubro as ImportRubro, on) }
        )
      );
      this.load.set({ state: 'ready', file: saved });
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      await this.reload();
    } finally {
      this.ticking.set(false);
    }
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', file: await firstValueFrom(this.api.getImportFile({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
