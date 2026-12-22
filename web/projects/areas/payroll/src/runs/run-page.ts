import { DOCUMENT } from '@angular/common';
import { ApplicationRef, ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { PayrollLotResponse, PayrollRunResponse, RunEmployeeResponse, RunLotResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  quantityText
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom, tap } from 'rxjs';
import { HeldCaseActions } from '../cases/case-actions';
import { runFromTrigger } from '../run-from-trigger';
import { HeldCasesPanel } from '../cases/cases-panel';
import { employeesText } from '../changes/changes-rules';
import { AdvanceCutPanel } from './advance-cut';
import { DimensionReadout } from './dimension-readout';
import { MonthlyEntriesPanel } from './monthly-entries';
import { RunDeductionsPanel } from './run-deductions';
import { type AnnexRefusal, annexRefusalOf, showsAnnex } from './annex-rules';
import { OperatorCardsPanel } from './operator-cards';
import { OperatorReportPanel } from './operator-report';
import { hasReport, submitBlock, submitBody } from './operator-rules';
import { PersonnelAnnex } from './personnel-annex';
import { type PayRunData, PayRunDialog } from './pay-dialog';
import {
  LOT_STATUS_TONE,
  type LotStatus,
  RUN_STATUS_TONE,
  type RunStatus,
  advanceSendable,
  canHold,
  canRecall,
  groupByPair,
  hasTransfer,
  isAdvance,
  isDraft,
  isPaidLot,
  isPayable,
  isPayableLot,
  isVoidable,
  payMethods,
  quantityUnit,
  returnStep,
  sideOf,
  STEP_PERMISSION
} from './runs-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; run: PayrollRunResponse };

/**
 * A payroll run (UC-PRL-019..029, UC-PRL-048, UC-PRL-075..079; slices 20d, T-PRL P1 and RUN-1): its totals, flags (a stale draft, the legal
 * parameters still pending review), the people of its flow, the employees with their concepts and payment method, its payment lots, the
 * held cases, the payments and the entry preview. The preparer recomputes, sends or discards a draft (`payroll.prepare`); the accountant
 * reviews it (`payroll.review`); another person authorizes it (`payroll.approve`), which opens its first lot, and may hold an employee out
 * of it with a note before (UC-PRL-075); treasury pays each lot (`payroll.pay`), which posts the lot's NOM and PROV entries; the reviewer
 * or the approver returns it to its draft with a reason; an approved run is voided while no lot is paid (`payroll.void`). Nothing is
 * closed (V338:Q5). The buttons follow the status and the codes; the API remains the control (BR-PRL-030, BR-PRL-040).
 */
@Component({
  selector: 'bba-payroll-run-page',
  imports: [
    PageHeaderComponent,
    ReasonComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    BannerComponent,
    RouterLink,
    KeyValueComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    HeldCasesPanel,
    AdvanceCutPanel,
    DimensionReadout,
    MonthlyEntriesPanel,
    RunDeductionsPanel,
    OperatorCardsPanel,
    OperatorReportPanel,
    PersonnelAnnex,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.runs.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'payroll.runs.title' | translate" [back]="backTarget" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (run(); as r) {
          <div class="run-body" [class.no-print]="annexShown(r) || reportPrint()">
            <bba-page-header [title]="r.number" [subtitle]="subtitle(r)" [back]="backTarget">
              <div meta>
                <bba-status-tag data-testid="run-status" [tone]="tone(r.status)" [label]="'payroll.runs.status.' + r.status | translate" />
              </div>
            </bba-page-header>

            @if (r.stale && isDraft(r.status)) {
              <bba-banner tone="warning" data-testid="run-stale">{{ 'payroll.runs.staleBanner' | translate }}</bba-banner>
            }
            @if (r.pendingKeys.length > 0) {
              <bba-banner tone="info" data-testid="run-pending-keys">
                {{ 'payroll.runs.pendingKeys' | translate: { n: r.pendingKeys.length } }}
                <a class="link" routerLink="/nomina/reglas" [state]="origin.from()">{{ 'payroll.runs.pendingKeysOpen' | translate }}</a>
              </bba-banner>
            }
            @if (isDraft(r.status) && r.pendingEmployees.length > 0) {
              <bba-banner tone="warning" data-testid="run-pending-employees" [attr.data-count]="r.pendingEmployees.length">{{
                'payroll.runs.pendingEmployees' | translate: { codes: r.pendingEmployees.join(', ') }
              }}</bba-banner>
            }
            @if (r.status === 'BORRADOR' && r.returnReason) {
              <bba-banner tone="warning" data-testid="run-returned">{{
                'payroll.runs.returned' | translate: { reason: r.returnReason }
              }}</bba-banner>
            }
            @if (r.advanceRunId) {
              <bba-banner tone="info" data-testid="run-advance-netted">
                {{ 'payroll.runs.advanceNetted' | translate }}
                <a class="link" [routerLink]="['/nomina/planillas', r.advanceRunId]" [state]="origin.from()" data-testid="advance-link">{{
                  'payroll.runs.advanceOpen' | translate
                }}</a>
              </bba-banner>
            }
            @if (isAdvance(r.kind)) {
              <bba-banner tone="info" data-testid="run-is-advance">{{ 'payroll.runs.advanceNote' | translate }}</bba-banner>
            }
            @if (annexRefusal(); as refusal) {
              <bba-banner tone="warning" data-testid="run-annex-changed" [attr.data-reason]="refusal.reason">
                {{ 'payroll.annex.changed.' + refusal.key | translate: { employees: refusal.employees } }}
                @if (canReturn(r)) {
                  <div action>
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="undo"
                      data-testid="annex-return"
                      [label]="'payroll.annex.returnToDraft' | translate"
                      (clicked)="giveBack(r)"
                    />
                  </div>
                }
              </bba-banner>
            }
            @if (r.status === 'ANULADA') {
              <bba-banner tone="info" data-testid="run-voided">{{
                'payroll.runs.voided' | translate: { reason: r.voidReason ?? '—', at: instant(r.voidedAt) }
              }}</bba-banner>
            }

            <div class="actions" data-testid="run-actions">
              @if (isDraft(r.status) && session.can('payroll.prepare') && r.preparedBy === session.me()?.user?.id) {
                <bba-button
                  variant="outlined"
                  icon="refresh"
                  data-testid="recompute-run"
                  [label]="'payroll.runs.actions.recompute' | translate"
                  (clicked)="recompute(r)"
                />
                <bba-button
                  variant="filled"
                  icon="send"
                  data-testid="submit-run"
                  [disabled]="r.stale || !sendable(r) || !operatorOk(r)"
                  [label]="'payroll.runs.actions.submit' | translate"
                  (clicked)="submit(r)"
                />
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="close"
                  data-testid="discard-run"
                  [label]="'payroll.runs.actions.discard' | translate"
                  (clicked)="discard(r)"
                />
              }
              @if (canRecall(r, session.me()?.user?.id, session.can('payroll.prepare'))) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="recall-run"
                  [label]="'payroll.runs.actions.recall' | translate"
                  (clicked)="recall(r)"
                />
              }
              @if (r.status === 'EN_REVISION' && session.can('payroll.review')) {
                <bba-button
                  variant="filled"
                  icon="fact_check"
                  data-testid="review-run"
                  [label]="'payroll.runs.actions.review' | translate"
                  (clicked)="review(r)"
                />
              }
              @if (r.status === 'VALIDADA' && session.can('payroll.approve')) {
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="approve-run"
                  [label]="'payroll.runs.actions.approve' | translate"
                  (clicked)="approve(r)"
                />
              }
              @if (canReturn(r)) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="undo"
                  data-testid="return-run"
                  [label]="'payroll.runs.actions.return' | translate"
                  (clicked)="giveBack(r)"
                />
              }
              @if (isPayable(r) && session.can('payroll.pay')) {
                <bba-button
                  variant="filled"
                  icon="payments"
                  data-testid="pay-run"
                  [disabled]="payLock.running()"
                  [label]="'payroll.runs.actions.pay' | translate"
                  (clicked)="pay(r)"
                />
              }
              @if (r.status === 'PAGADA' && r.lots.length === 0 && session.can('payroll.pay') && transfers(r)) {
                <bba-button
                  variant="outlined"
                  icon="download"
                  data-testid="bank-file"
                  [loading]="downloading()"
                  [label]="'payroll.runs.actions.bankFile' | translate"
                  (clicked)="bankFile(r)"
                />
              }
              @if (
                r.lots.length === 0 &&
                (r.status === 'CERRADA' || (r.status === 'PAGADA' && !isAdvance(r.kind))) &&
                session.can('payroll.read')
              ) {
                <bba-button
                  variant="outlined"
                  icon="receipt_long"
                  data-testid="payslips"
                  [label]="'payroll.runs.actions.payslips' | translate"
                  (clicked)="payslips(r)"
                />
              }
              @if (r.status === 'PAGADA' && r.lots.length === 0 && session.can('payroll.void')) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="undo"
                  data-testid="void-payment"
                  [label]="'payroll.runs.actions.voidPayment' | translate"
                  (clicked)="voidPayment(r)"
                />
              }
              @if (voidable(r.status) && session.can('payroll.void')) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-run"
                  [label]="'payroll.runs.actions.void' | translate"
                  (clicked)="voidRun(r)"
                />
              }
            </div>

            @if (submitHint(r); as hint) {
              <bba-reason data-testid="submit-hint" [text]="hint" />
            }

            @if (operatorCheckShown(r)) {
              <div class="operator-check" data-testid="operator-check">
                <bba-checkbox
                  data-testid="operator-checked"
                  [label]="checkLabel(r)"
                  [checked]="operatorChecked()"
                  [disabled]="operatorBlock(r) !== null"
                  (checkedChange)="operatorChecked.set($event)"
                />
                @if (operatorBlock(r); as block) {
                  <bba-reason data-testid="operator-hint" [attr.data-block]="block" [text]="'payroll.operator.check.block.' + block" />
                }
              </div>
            }

            <nav class="index no-print" data-testid="run-index" [attr.aria-label]="'payroll.runs.index.label' | translate">
              @for (part of index(r); track part) {
                <a class="link" [href]="'#run-' + part" [attr.data-testid]="'run-index-' + part" (click)="goTo($event, part)">{{
                  'payroll.runs.index.' + part | translate
                }}</a>
              }
            </nav>

            <div class="sections" id="run-summary">
              <bba-card [heading]="'payroll.runs.totals' | translate">
                <bba-key-value data-testid="run-totals" [items]="totals()" />
              </bba-card>
              <bba-card [heading]="'payroll.runs.approval' | translate">
                <bba-key-value data-testid="run-approval" [items]="approval()" />
              </bba-card>
            </div>

            @if (r.advance) {
              <bba-advance-cut-panel [run]="r" [reloadRun]="reloadRun" (dirtyChange)="cutDirty.set($event)" />
            }

            <div class="group" id="run-news">
              <bba-monthly-entries-panel [run]="r" [reloadRun]="reloadRun" />
              <bba-run-deductions-panel [run]="r" [reloadRun]="reloadRun" />
              <bba-operator-cards-panel [run]="r" [reloadRun]="reloadRun" />
            </div>

            @if (liveLots(r).length > 0) {
              <section class="section" data-testid="run-lots-section">
                <h2 class="heading">{{ 'payroll.runs.lots' | translate }}</h2>
                <bba-table data-testid="run-lots" [label]="'payroll.runs.lots' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                      <th scope="col" class="num hide-sm">{{ 'payroll.runs.columns.employees' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                      <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (lot of liveLots(r); track lot.id) {
                      <tr data-testid="run-lot" [attr.data-number]="lot.number" [attr.data-status]="lot.status">
                        <td class="cell-nowrap">
                          <a class="link mono" data-testid="lot-link" [routerLink]="['/nomina/lotes', lot.id]" [state]="origin.from()">{{
                            lot.number
                          }}</a>
                          @if (lot.sequence > 0) {
                            <span class="text-secondary" data-testid="lot-complement">
                              · {{ 'payroll.lots.complement' | translate: { n: lot.sequence } }}</span
                            >
                          }
                        </td>
                        <td>
                          <bba-status-tag [tone]="lotTone(lot.status)" [label]="'payroll.lots.status.' + lot.status | translate" />
                        </td>
                        <td class="num hide-sm">{{ lot.employeeCount }}</td>
                        <td class="num">{{ money(lot.amount) }}</td>
                        <td>
                          <div class="lot-actions">
                            @if (payable(lot) && session.can('payroll.pay')) {
                              <bba-button
                                size="sm"
                                variant="filled"
                                icon="payments"
                                data-testid="pay-lot"
                                [label]="'payroll.runs.actions.payLot' | translate"
                                [disabled]="payLock.running()"
                                (clicked)="payLot(r, lot)"
                              />
                            }
                            @if (paid(lot) && session.can('payroll.pay')) {
                              <bba-button
                                size="sm"
                                variant="outlined"
                                icon="download"
                                data-testid="lot-bank-file"
                                [loading]="downloading()"
                                [label]="'payroll.runs.actions.bankFile' | translate"
                                (clicked)="lotBankFile(r, lot)"
                              />
                            }
                            @if (paid(lot) && !isAdvance(r.kind) && session.can('payroll.read')) {
                              <bba-button
                                size="sm"
                                variant="outlined"
                                icon="receipt_long"
                                data-testid="lot-payslips"
                                [label]="'payroll.runs.actions.payslips' | translate"
                                (clicked)="lotPayslips(r, lot)"
                              />
                            }
                            @if (paid(lot) && session.can('payroll.void')) {
                              <bba-button
                                size="sm"
                                variant="outlined"
                                tone="warn"
                                icon="undo"
                                data-testid="void-lot-payment"
                                [label]="'payroll.runs.actions.voidPayment' | translate"
                                (clicked)="voidLotPayment(r, lot)"
                              />
                            }
                          </div>
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              </section>
            }

            @if (r.heldCases.length > 0) {
              <section class="section" data-testid="run-cases-section">
                <h2 class="heading">{{ 'payroll.runs.cases' | translate }}</h2>
                <bba-held-cases-panel [runId]="r.id" [refreshOn]="r.version" [compact]="true" [reloadHolder]="reloadRun" />
              </section>
            }

            <section class="section" id="run-employees">
              <h2 class="heading">{{ 'payroll.runs.employees' | translate }}</h2>
              <bba-table data-testid="run-employees" [label]="'payroll.runs.employees' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.gross' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.deductions' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.runs.columns.method' | translate }}</th>
                    <th scope="col">
                      <span class="visually-hidden">{{ 'payroll.attendance.actions' | translate }}</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (employee of r.employees; track employee.fileId) {
                    <tr data-testid="run-employee" [attr.data-code]="employee.employeeCode">
                      <th scope="row">
                        <span class="mono code">{{ employee.employeeCode }}</span>
                        <span class="text-secondary name">{{ employee.name }}</span>
                        @if (employee.salaryChanged) {
                          <span class="text-secondary" data-testid="salary-changed">{{ 'payroll.runs.salaryChanged' | translate }}</span>
                        }
                        @if (employee.loanBalance !== null && employee.loanBalance !== undefined) {
                          <span class="text-secondary name" data-testid="run-loan-balance">{{
                            'payroll.runs.loanBalance' | translate: { amount: money(employee.loanBalance) }
                          }}</span>
                        }
                      </th>
                      <td class="num">{{ money(employee.gross) }}</td>
                      <td class="num">{{ money(employee.deductions) }}</td>
                      <td class="num">{{ money(employee.net) }}</td>
                      <td class="hide-sm cell-nowrap" data-testid="run-employee-method" [attr.data-method]="employee.paymentMethod">
                        {{ 'payroll.paymentMethods.' + employee.paymentMethod | translate }}
                        @if (employee.chequeNumber) {
                          <span class="text-secondary mono" data-testid="run-employee-cheque"> {{ employee.chequeNumber }}</span>
                        }
                      </td>
                      <td class="cell-nowrap">
                        @if (heldStage(r, employee.employeeCode); as stage) {
                          <bba-status-tag
                            data-testid="employee-held"
                            tone="warning"
                            [label]="'payroll.cases.held' | translate"
                            [attr.data-stage]="stage"
                          />
                        } @else if (holdable(r)) {
                          <bba-button
                            variant="text"
                            icon="front_hand"
                            data-testid="hold-employee"
                            [label]="'payroll.cases.mark.action' | translate"
                            (clicked)="hold(r, employee)"
                          />
                        }
                        <bba-button
                          variant="text"
                          icon="expand_more"
                          data-testid="toggle-lines"
                          [label]="(isOpen(employee) ? 'payroll.runs.hideLines' : 'payroll.runs.showLines') | translate"
                          (clicked)="toggle(employee)"
                        />
                      </td>
                    </tr>
                    @if (isOpen(employee)) {
                      @for (line of employee.lines; track $index) {
                        <tr data-testid="run-line" [attr.data-concept]="line.concept">
                          <td colspan="2" class="line">
                            {{ 'payroll.runs.concept.' + line.concept | translate }}
                            @if (line.quantity !== null && line.quantity !== undefined) {
                              <span class="text-secondary">
                                ·
                                {{ 'payroll.runs.unit.' + unit(line.concept) | translate: { value: quantity(line.quantity) } }}
                              </span>
                            }
                            @if (line.concept === 'PRESTAMO_ABONO' && employee.loanBalance !== null && employee.loanBalance !== undefined) {
                              <span class="text-secondary" data-testid="run-line-loan-balance">
                                · {{ 'payroll.runs.loanBalance' | translate: { amount: money(employee.loanBalance) } }}</span
                              >
                            }
                            @if (line.adjustReason) {
                              <span class="text-secondary"> · {{ line.adjustReason }}</span>
                            }
                          </td>
                          <td class="num" colspan="2" [class.negative]="line.amount < 0">
                            {{ money(line.amount) }}
                            <span class="text-secondary side">{{ 'payroll.runs.side.' + side(line.concept) | translate }}</span>
                          </td>
                          <td colspan="2"></td>
                        </tr>
                      }
                    }
                  }
                </tbody>
              </bba-table>
            </section>

            @if (r.payments.length > 0) {
              <section class="section" id="run-payments">
                <h2 class="heading">{{ 'payroll.runs.payments' | translate }}</h2>
                <bba-table data-testid="run-payments" [label]="'payroll.runs.payments' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.runs.pay.date' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.pay.lot' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.pay.bank' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.pay.split' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.pay.status' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.pay.recordedBy' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (payment of r.payments; track payment.id) {
                      <tr data-testid="run-payment" [attr.data-status]="payment.status">
                        <td>{{ date(payment.paymentDate) }}</td>
                        <td class="mono" data-testid="run-payment-lot">
                          @if (payment.lotId) {
                            <a class="link" [routerLink]="['/nomina/lotes', payment.lotId]" [state]="origin.from()">{{
                              payment.lotNumber
                            }}</a>
                          } @else {
                            {{ payment.lotNumber ?? '—' }}
                          }
                        </td>
                        <td>{{ payment.bankAccountName }}</td>
                        <td class="num">{{ money(payment.amount) }}</td>
                        <td data-testid="run-payment-split">
                          @if (payment.transferAmount > 0) {
                            <span>{{ 'payroll.runs.pay.transferOf' | translate: { amount: money(payment.transferAmount) } }}</span>
                            <span class="text-secondary mono"> {{ payment.transferReference }}</span>
                          }
                          @for (cheque of payment.cheques; track cheque.employeeId) {
                            <span class="split" data-testid="run-payment-cheque">
                              {{ 'payroll.runs.pay.chequeOf' | translate: { code: cheque.employeeCode, amount: money(cheque.amount) } }}
                              <span class="text-secondary mono">{{ cheque.number }}</span>
                            </span>
                          }
                        </td>
                        <td>
                          <bba-status-tag
                            [tone]="payment.status === 'PAGADO' ? 'success' : 'danger'"
                            [label]="'payroll.runs.pay.statuses.' + payment.status | translate"
                          />
                          @if (payment.voidReason) {
                            <span class="text-secondary"> · {{ payment.voidReason }}</span>
                          }
                        </td>
                        <td>
                          {{ payment.recordedByName ?? '—' }}
                          @if (payment.entryId) {
                            <a class="link mono" [routerLink]="['/contabilidad/partidas', payment.entryId]" [state]="origin.from()">{{
                              payment.entryNumber
                            }}</a>
                          } @else {
                            <span class="text-secondary mono"> {{ payment.entryNumber }}</span>
                          }
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              </section>
            }

            <section class="section" id="run-entry">
              <h2 class="heading">{{ (r.entryNumber ? 'payroll.runs.entryPostedTitle' : 'payroll.runs.entry') | translate }}</h2>
              @if (isAdvance(r.kind)) {
                <p class="text-secondary" data-testid="run-entry-advance">{{ 'payroll.runs.entryAdvance' | translate }}</p>
              } @else {
                <p class="text-secondary">
                  @if (r.entryNumber && r.entryId) {
                    {{ 'payroll.runs.entryPostedLead' | translate }}
                    <a
                      class="link mono"
                      data-testid="run-entry-link"
                      [routerLink]="['/contabilidad/partidas', r.entryId]"
                      [state]="origin.from()"
                      >{{ r.entryNumber }}</a
                    >
                  } @else {
                    {{ (r.entryNumber ? 'payroll.runs.entryPosted' : 'payroll.runs.entryPreview') | translate: { number: r.entryNumber } }}
                  }
                </p>
                <bba-table data-testid="run-entry" [label]="'payroll.runs.entry' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.runs.columns.role' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.columns.debit' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.columns.credit' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (group of pairs(); track $index) {
                      <tr class="pair" data-testid="entry-pair" [attr.data-balanced]="group.debit === group.credit">
                        <th scope="colgroup">
                          {{ pairLabel(group.costCenterId, group.businessLineId) }}
                        </th>
                        <td class="num">{{ money(group.debit) }}</td>
                        <td class="num">{{ money(group.credit) }}</td>
                      </tr>
                      @for (line of group.lines; track $index) {
                        <tr data-testid="entry-line" [attr.data-role]="line.role">
                          <td class="line">
                            {{ 'payroll.runs.role.' + line.role | translate }}
                            @if (!line.accountId) {
                              <span class="text-secondary" data-testid="entry-no-account">
                                · {{ 'payroll.runs.noAccount' | translate }}</span
                              >
                            }
                          </td>
                          <td class="num">{{ line.debit > 0 ? money(line.debit) : '' }}</td>
                          <td class="num">{{ line.credit > 0 ? money(line.credit) : '' }}</td>
                        </tr>
                      }
                    }
                  </tbody>
                </bba-table>
                <bba-dimension-readout [rows]="r.dimensionBalance" [options]="dimensions()" />
              }
            </section>
          </div>
          <bba-operator-report-panel
            id="run-report"
            [run]="r"
            [dimensions]="dimensions()"
            [class.no-print]="!reportPrint()"
            [reloadRun]="reloadRun"
            (printRequested)="printReport()"
          />
          @if (annexShown(r)) {
            <bba-personnel-annex [class.no-print]="reportPrint()" [runId]="r.id" [runNet]="r.net" [refreshOn]="r.version" />
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .run-body {
      display: contents;
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .index {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
    }
    #run-summary,
    #run-news,
    #run-employees,
    #run-payments,
    #run-entry {
      scroll-margin-block-start: var(--space-6);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .operator-check {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(20rem, 1fr));
      gap: var(--space-4);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .line {
      padding-inline-start: var(--space-6);
    }
    .side {
      margin-inline-start: var(--space-2);
    }
    .negative {
      color: var(--danger);
    }
    .pair th,
    .pair td {
      background: var(--bg-sunken);
      font-weight: var(--font-weight-semibold);
    }
    .split {
      display: block;
    }
    .lot-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollRunPage {
  readonly id = input.required<string>();

  private readonly api = inject(PrlApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly files = inject(FileDownload);
  private readonly dim = inject(DimApi);
  private readonly heldCases = inject(HeldCaseActions);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a …": the page the run was opened from, else the list of runs (UX-2). */
  protected readonly backTarget = this.origin.back({
    url: '/nomina/planillas',
    label: this.translate.instant('payroll.runs.back') as string
  });
  /** The names of the cost centres and business lines the preview's pairs show; empty when the person may not read them. */
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  /** One payment at a time: from the press, over the lot's read and the dialog, until the run is read again (GEN-10). */
  protected readonly payLock = new ActionLock();
  /** The read a confirmation waits for, and the panels run after their own writes. */
  protected readonly reloadRun = (): Promise<void> => this.reload();
  /** "Imprimir reporte" is on: only the operator report prints (the rest of the page and the annex are `no-print` meanwhile). */
  protected readonly reportPrint = signal(false);
  /** "He revisado el reporte del operador" (UC-PRL-092): ticked against one report; a new report or a recomputation clears it. */
  protected readonly operatorChecked = signal(false);
  private readonly checkScope = computed(() => `${this.run()?.operatorReport?.id}:${this.run()?.version}`);
  private readonly appRef = inject(ApplicationRef);
  private readonly document = inject(DOCUMENT);
  /** The cut's form differs from what the server holds (RUN-2): an advance is not sent until it is saved and sealed. */
  protected readonly cutDirty = signal(false);
  protected readonly canRecall = canRecall;
  private readonly opened = signal<ReadonlySet<string>>(new Set());
  protected readonly isDraft = isDraft;
  /** `PRL_ANNEX_CHANGED` from the review or the approval (UC-PRL-126): the notice that offers the return stays after the dialog closes. */
  protected readonly annexRefusal = signal<AnnexRefusal | null>(null);
  protected readonly isAdvance = isAdvance;
  protected readonly isPayable = isPayable;

  protected readonly run = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.run : null;
  });

  /** UC-PRL-019: the entry's preview by business line and cost centre (BR-PRL-041). */
  protected readonly pairs = computed(() => groupByPair(this.run()?.entryPreview ?? []));

  protected readonly totals = computed<KeyValueItem[]>(() => {
    const r = this.run();
    if (!r) return [];
    return [
      { label: this.t('columns.gross'), value: formatMoney(r.gross) },
      { label: this.t('columns.deductions'), value: formatMoney(r.deductions) },
      { label: this.t('columns.net'), value: formatMoney(r.net) },
      { label: this.t('employerCost'), value: formatMoney(r.employerCost) },
      { label: this.t('provisions'), value: formatMoney(r.provisions) },
      { label: this.t('columns.employees'), value: String(r.employeeCount) }
    ];
  });

  protected readonly approval = computed<KeyValueItem[]>(() => {
    const r = this.run();
    if (!r) return [];
    const at = (instant: string | null | undefined) => (instant ? ` · ${formatInstant(instant)}` : '');
    const items: KeyValueItem[] = [{ label: this.t('preparedBy'), value: r.preparedByName ?? '—' }];
    // An advance reads no novelty, so nobody validated one (BR-PRL-021).
    if (r.validatedAt) items.push({ label: this.t('validatedBy'), value: `${r.validatedByName ?? '—'} · ${formatInstant(r.validatedAt)}` });
    items.push(
      { label: this.t('reviewedBy'), value: `${r.reviewedByName ?? '—'}${at(r.reviewedAt)}` },
      { label: this.t('approvedBy'), value: `${r.approvedByName ?? '—'}${at(r.approvedAt)}` }
    );
    // Only a run closed before the lots (V338:Q5) has a closer.
    if (r.closedAt) items.push({ label: this.t('closedBy'), value: `${r.closedByName ?? '—'}${at(r.closedAt)}` });
    if (r.approval) items.push({ label: this.t('round'), value: this.t(`roundStatus.${r.approval.status}`) });
    if (r.returnReason) items.push({ label: this.t('returnReason'), value: r.returnReason });
    if (r.entryNumber) items.push({ label: this.t('entryNumber'), value: r.entryNumber, mono: true });
    return items;
  });

  constructor() {
    void this.loadDimensions();
    effect(() => {
      this.checkScope();
      untracked(() => this.operatorChecked.set(false));
    });
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  /** The dimension values' names for the pairs; a person without the permission sees the pairs unnamed. */
  private async loadDimensions(): Promise<void> {
    try {
      this.dimensions.set(await loadDimensionOptions(this.dim));
    } catch {
      this.dimensions.set(NO_DIMENSIONS);
    }
  }

  /** A pair as "centro · línea", by name; "Sin dimensión" for the lines that carry neither (the bank side). */
  protected pairLabel(costCenterId: string | null, businessLineId: string | null): string {
    if (!costCenterId && !businessLineId) return this.t('pairNone');
    const name = (kind: 'cost-centers' | 'business-lines', id: string | null) => {
      if (!id) return '—';
      const found = this.dimensions()[kind].find((option) => option.value === id);
      return found ? `${found.code} ${found.label}` : '—';
    };
    return `${name('cost-centers', costCenterId)} · ${name('business-lines', businessLineId)}`;
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', run: await firstValueFrom(this.api.getPayrollRun({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The sections the run's index jumps to (PAY-04): the operator report only when the run has one. */
  protected index(run: PayrollRunResponse): string[] {
    const parts = ['summary', 'news', 'employees'];
    if (run.payments.length > 0) parts.push('payments');
    parts.push('entry');
    if (hasReport(run)) parts.push('report');
    return parts;
  }

  protected goTo(event: Event, part: string): void {
    event.preventDefault();
    this.document.getElementById(`run-${part}`)?.scrollIntoView({ block: 'start' });
  }

  protected voidable = isVoidable;

  protected tone(status: string) {
    return RUN_STATUS_TONE[status as RunStatus];
  }

  protected subtitle(run: PayrollRunResponse): string {
    const part = run.aguinaldoPart && run.aguinaldoPart !== 'FULL' ? ` (${this.t(`aguinaldoPart.${run.aguinaldoPart}`)})` : '';
    return `${formatDate(run.periodStart)} - ${formatDate(run.periodEnd)} · ${this.t(`kind.${run.kind}`)}${part}`;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  protected quantity(thousandths: number): string {
    return quantityText(thousandths);
  }

  protected unit(concept: string): string {
    return quantityUnit(concept);
  }

  protected side(concept: string): string {
    return sideOf(concept);
  }

  protected isOpen(employee: RunEmployeeResponse): boolean {
    return this.opened().has(employee.fileId);
  }

  protected toggle(employee: RunEmployeeResponse): void {
    const next = new Set(this.opened());
    if (!next.delete(employee.fileId)) next.add(employee.fileId);
    this.opened.set(next);
  }

  private headers(run: PayrollRunResponse) {
    return { 'If-Match': `"${run.version}"` };
  }

  /** A step was made and the run read again. */
  private done(message: string): void {
    this.annexRefusal.set(null);
    this.toast.success(this.translate.instant(message));
  }

  /** Whether the run's page carries the annex (a run past its draft, for who reads payroll): then only the annex prints. */
  protected annexShown(run: PayrollRunResponse): boolean {
    return showsAnnex(run) && this.session.can('payroll.read');
  }

  /** UC-PRL-092: the browser's print of the operator report alone: the page is marked `no-print` and rendered before printing, then put back. */
  protected printReport(): void {
    this.reportPrint.set(true);
    this.appRef.tick();
    try {
      this.document.defaultView?.print();
    } finally {
      this.reportPrint.set(false);
    }
  }

  /** UC-PRL-020. */
  protected recompute(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.recompute.title',
        message: 'payroll.runs.recompute.message',
        confirmLabel: 'payroll.runs.recompute.confirm',
        icon: 'refresh',
        refresh: this.reloadRun,
        action: () => this.api.recomputePayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.recomputed');
      });
  }

  /** Whether an advance may be sent: its load sealed by the person sending it, still current, with no unsaved edit; other runs always. */
  protected sendable(run: PayrollRunResponse): boolean {
    if (!isAdvance(run.kind)) return true;
    return !this.cutDirty() && advanceSendable(run, this.session.me()?.user?.id);
  }

  /** The text under the actions telling why "Enviar" is shut (RUN-2, UC-PRL-082): the key of the hint, or null. */
  protected submitHint(run: PayrollRunResponse): string | null {
    if (!isAdvance(run.kind) || !isDraft(run.status) || this.sendable(run)) return null;
    return this.cutDirty() ? 'payroll.runs.cut.hint.dirty' : 'payroll.runs.cut.hint.unsealed';
  }

  /** UC-PRL-083: the preparer takes a submitted advance back to its draft to correct the cut; the review and the seal are cleared. */
  protected recall(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.recall.title',
        message: 'payroll.runs.recall.message',
        params: { number: run.number },
        confirmLabel: 'payroll.runs.recall.confirm',
        icon: 'edit',
        refresh: this.reloadRun,
        action: () => this.api.recallPayrollAdvance({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.recalled');
      });
  }

  /** UC-PRL-092: the operator's check belongs to the draft of an ordinary run or an advance, for the one who prepared and sends it. */
  protected operatorCheckShown(run: PayrollRunResponse): boolean {
    return isDraft(run.status) && hasReport(run) && this.session.can('payroll.prepare') && run.preparedBy === this.session.me()?.user?.id;
  }

  /** What stops the check, or null when it may be ticked. */
  protected operatorBlock(run: PayrollRunResponse) {
    return submitBlock(run, this.session.me()?.user?.id);
  }

  /** "Enviar" waits for the check on a kind that has a report; the API checks it again. */
  protected operatorOk(run: PayrollRunResponse): boolean {
    return !hasReport(run) || (this.operatorBlock(run) === null && this.operatorChecked());
  }

  protected checkLabel(run: PayrollRunResponse): string {
    return this.translate.instant('payroll.operator.check.label', { number: run.operatorReport?.number ?? '' });
  }

  /** UC-PRL-021. */
  protected submit(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.submit.title',
        message: 'payroll.runs.submit.message',
        params: { number: run.number },
        confirmLabel: 'payroll.runs.submit.confirm',
        icon: 'send',
        // PRL_CHANGES_PENDING (UC-PRL-021 E5) names the files whose pay change or staff document is still pending (a list of codes).
        errorParams: (error) => ({ ...error.params, employees: employeesText(error.params['employees']) }),
        refresh: this.reloadRun,
        // The ordinary run and the advance name the report the operator checked (UC-PRL-021 E15..E17); the others send no body.
        action: () => this.api.submitPayrollRun({ path: { id: run.id }, header: this.headers(run) }, submitBody(run))
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.submitted');
      });
  }

  /** UC-PRL-048: the accountant's validation step; the run is the version read (`If-Match`). */
  protected review(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.review.title',
        message: 'payroll.runs.review.message',
        params: { number: run.number },
        confirmLabel: 'payroll.runs.review.confirm',
        icon: 'fact_check',
        refresh: this.reloadRun,
        action: () => this.watchAnnex(this.api.reviewPayrollRun({ path: { id: run.id }, header: this.headers(run) }))
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.reviewed');
      });
  }

  /** UC-PRL-022: the approval opens the run's first lot and sends the held marks to the accountant; payments post, not the approval. */
  protected approve(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.approve.title',
        message: 'payroll.runs.approve.message',
        params: { number: run.number },
        confirmLabel: 'payroll.runs.approve.confirm',
        icon: 'task_alt',
        // PRL_ADVANCE_OVER_CEILING (UC-PRL-022 E10) names the files over their ceiling (a list of codes).
        errorParams: (error) => ({ ...error.params, employees: employeesText(error.params['employees']) }),
        refresh: this.reloadRun,
        action: () => this.watchAnnex(this.api.approvePayrollRun({ path: { id: run.id }, header: this.headers(run) }))
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.approved');
      });
  }

  /** Whether the person may return the run: the reviewer from `EN_REVISION`, the approver from `VALIDADA` or `APROBADA` (UC-PRL-023). */
  protected canReturn(run: PayrollRunResponse): boolean {
    const step = returnStep(run.status);
    // An approved run with a lot paid is not returned: its payment is voided first (BR-PRL-051).
    const paid = run.status === 'APROBADA' && run.lots.some((lot) => lot.status === 'PAGADO');
    return step !== null && !paid && this.session.can(STEP_PERMISSION[step]);
  }

  /** UC-PRL-023: back to the draft with a reason. */
  protected giveBack(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.return.title',
        message: 'payroll.runs.return.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.return.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.return.reason', maxLength: 200, singleLine: true },
        refresh: this.reloadRun,
        action: (reason) => this.api.rejectPayrollRun({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.returnedToast');
      });
  }

  protected transfers(run: PayrollRunResponse): boolean {
    return hasTransfer(payMethods(run));
  }

  /** UC-PRL-024. */
  protected discard(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.discard.title',
        message: 'payroll.runs.discard.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.discard.confirm',
        icon: 'close',
        refresh: this.reloadRun,
        action: () => this.api.discardPayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.discarded');
      });
  }

  /** UC-PRL-025: the entry is reversed. */
  protected voidRun(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.void.title',
        message: 'payroll.runs.void.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.void.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.void.reason', maxLength: 200, singleLine: true },
        refresh: this.reloadRun,
        action: (reason) => this.api.voidPayrollRun({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.voidedToast');
      });
  }

  protected lotTone(status: string) {
    return LOT_STATUS_TONE[status as LotStatus];
  }

  protected payable(lot: RunLotResponse): boolean {
    return isPayableLot(lot);
  }

  protected paid(lot: RunLotResponse): boolean {
    return isPaidLot(lot);
  }

  /** The stage of the employee's live case, if any: its code is the run's `heldCases` key. */
  protected heldStage(run: PayrollRunResponse, code: string): string | null {
    return run.heldCases.find((held) => held.employeeCode === code)?.stage ?? null;
  }

  protected holdable(run: PayrollRunResponse): boolean {
    return canHold(run, (code) => this.session.can(code));
  }

  /** UC-PRL-075: "Retener a esta persona", with Gerencia's note, while the run waits for its approval. */
  protected async hold(run: PayrollRunResponse, employee: RunEmployeeResponse): Promise<void> {
    await this.heldCases.mark(run, employee, this.reloadRun);
  }

  /** UC-PRL-026 (RUN-1): the lot's payment posts its NOM and PROV entries; the dialog is given the lot with the recipients' snapshot. */
  protected async payLot(run: PayrollRunResponse, lot: RunLotResponse): Promise<void> {
    await runFromTrigger(this.payLock, async () => {
      let detail: PayrollLotResponse;
      try {
        detail = await firstValueFrom(this.api.getPayrollLot({ path: { id: lot.id } }));
      } catch (error) {
        const failure = toApiError(error);
        this.toast.error(errorKey(failure.code), failure.params);
        return;
      }
      await this.payment({ run, lot: detail });
    });
  }

  /** The payment's dialog, and the run read again once it paid. */
  private async payment(data: PayRunData): Promise<void> {
    // write-lock-ignore: called only from pay() and payLot(), inside payLock
    const paid: unknown = await firstValueFrom(this.dialog.open(PayRunDialog, { ...dialogSize('md'), data }).afterClosed());
    if (!paid) return;
    this.done('payroll.runs.paidToast');
    await this.reload();
  }

  /** UC-PRL-027: the bank's file of a paid lot, one row per employee. */
  protected async lotBankFile(run: PayrollRunResponse, lot: RunLotResponse): Promise<void> {
    this.downloading.set(true);
    try {
      await this.files.get(`/api/v1/payroll/runs/${run.id}/payment/bank-file`, { lotId: lot.id }, 'text/csv', `${lot.number}-banco.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  /** UC-PRL-028: the pay slips of a paid lot. */
  protected lotPayslips(run: PayrollRunResponse, lot: RunLotResponse): void {
    void this.router.navigate(['/nomina/planillas', run.id, 'boletas'], { queryParams: { lote: lot.id }, state: this.origin.from() });
  }

  /** UC-PRL-029: another person voids the lot's payment; both entries are reversed and the lot is payable again. */
  protected voidLotPayment(run: PayrollRunResponse, lot: RunLotResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.voidPayment.title',
        message: 'payroll.runs.voidPayment.messageLot',
        params: { number: lot.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.voidPayment.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.voidPayment.reason', maxLength: 500, singleLine: true },
        refresh: this.reloadRun,
        action: (reason) =>
          this.api.voidPayrollPayment(
            { path: { id: run.id }, query: { lotId: lot.id }, header: this.headers(run) },
            { reason: reason.trim() }
          )
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.paymentVoidedToast');
      });
  }

  /** The lots a run stands on: the ones a return dropped (`ANULADO`) are history, not listed (UC-PRL-023, TC-PRL-023-10). */
  protected liveLots(run: PayrollRunResponse): RunLotResponse[] {
    return run.lots.filter((lot) => lot.status !== 'ANULADO');
  }

  /** UC-PRL-026: a run built before the lots is paid whole: one entry EG from a bank account, a transfer for some and a cheque each for the others. */
  protected async pay(run: PayrollRunResponse): Promise<void> {
    await runFromTrigger(this.payLock, () => this.payment({ run }));
  }

  /** UC-PRL-027: the bank's file of the paid run, one row per employee. */
  protected async bankFile(run: PayrollRunResponse): Promise<void> {
    this.downloading.set(true);
    try {
      await this.files.get(`/api/v1/payroll/runs/${run.id}/payment/bank-file`, {}, 'text/csv', `${run.number}-banco.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  /** UC-PRL-028: the pay slips to print and sign. */
  protected payslips(run: PayrollRunResponse): void {
    void this.router.navigate(['/nomina/planillas', run.id, 'boletas'], { state: this.origin.from() });
  }

  /** UC-PRL-029: another person voids the payment; its entry is reversed and the run is payable again. */
  protected voidPayment(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.voidPayment.title',
        message: isAdvance(run.kind) ? 'payroll.runs.voidPayment.messageAdvance' : 'payroll.runs.voidPayment.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.voidPayment.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.voidPayment.reason', maxLength: 500, singleLine: true },
        refresh: this.reloadRun,
        action: (reason) => this.api.voidPayrollPayment({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.paymentVoidedToast');
      });
  }

  /** Keeps a `PRL_ANNEX_CHANGED` refusal of a step, to offer the way out (the return, then a new submission); the dialog shows it too. */
  private watchAnnex<T>(request: Observable<T>): Observable<T> {
    return request.pipe(
      tap({
        error: (error) => {
          const failure = toApiError(error);
          this.annexRefusal.set(annexRefusalOf(failure.code, failure.params));
        }
      })
    );
  }

  private t(key: string): string {
    return this.translate.instant(`payroll.runs.${key}`);
  }
}
