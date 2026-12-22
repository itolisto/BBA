import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { EventFormatter } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LoanCollections } from '../collections/loan-collections';
import { SectionIndex, type SectionIndexItem } from '../section-index';
import { LoanDecisions } from '../approvals/loan-decisions';
import { bpsToPercent } from '../members/member-rules';
import { PromissoryDialog, type PromissoryDialogData } from './promissory-dialog';
import { ReceiveDialog, type ReceiveDialogData } from './receive-dialog';
import { SignedPromissoryDialog, type SignedPromissoryDialogData } from './signed-promissory-dialog';
import { TermsDialog, type TermsDialogData } from './terms-dialog';
import {
  type DocumentKind,
  type LoanAction,
  documentSlug,
  freeSeats,
  loanActions,
  progressOf,
  routeOf,
  toneOfStatus
} from './request-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; loan: AssociationLoanResponse };

const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/**
 * A loan request's page (UC-ASO-043): V338's stage layout adapted to our states. A header with the folio, the member and the
 * status; the next step and the actions of the stage (edit or discard a quote, receive it with the analysis, issue the pagaré, file
 * the signed one); the documents with their numbers and "Imprimir" (UC-ASO-048); the terms; the plan (computed until the approval,
 * stored after); the credit's round and the release's signatures; the disbursement; the history. The credit's decision and the
 * release's signatures are offered here too (the same dialogs as "Autorizaciones de crédito"), to who holds the route's code or a
 * seat not signed yet; the disbursement is Treasury's, and here it is read. Every write sends the version on screen as `If-Match`,
 * and a `412` reloads the loan and asks to review. The server decides (the creator, the analyst and the first signer are refused
 * and the refusal is shown); the buttons only follow the permission.
 */
@Component({
  selector: 'bba-request-page',
  imports: [
    BannerComponent,
    ButtonComponent,
    CardComponent,
    ErrorStateComponent,
    KeyValueComponent,
    LoanCollections,
    PageHeaderComponent,
    RouterLink,
    SectionIndex,
    SpinnerComponent,
    StatusTagComponent,
    StepperComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.requests.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'association.requests.list.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (loan(); as l) {
          <bba-page-header [title]="l.folio" [back]="back">
            <div meta class="meta">
              <a class="link" data-testid="loan-member" [routerLink]="['/asociacion/socios', l.memberId]" [state]="origin.from()">{{
                l.memberName
              }}</a>
              <span class="text-secondary mono">{{ l.memberNumber }}</span>
              <bba-status-tag
                data-testid="loan-status"
                [tone]="tone(l.status)"
                [label]="'association.requests.status.' + l.status | translate"
              />
            </div>
            <div actions>
              @if (has('PLAN_XLSX')) {
                <bba-button
                  variant="outlined"
                  icon="download"
                  data-testid="download-plan"
                  [label]="'association.requests.page.xlsx' | translate"
                  [loading]="exporting()"
                  (clicked)="download()"
                />
              }
            </div>
          </bba-page-header>

          @if (conflict()) {
            <bba-banner tone="warning" data-testid="loan-conflict">{{ 'association.requests.page.conflict' | translate }}</bba-banner>
          }
          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="loan-error">{{ failure.key | translate: failure.params }}</bba-banner>
          }

          <bba-section-index data-testid="section-index" [label]="'association.requests.page.index' | translate" [items]="index()" />

          <div class="sections">
            <bba-card id="sec-next" [heading]="'association.requests.page.next' | translate">
              <p data-testid="stage-text">{{ 'association.requests.stage.' + l.status | translate }}</p>
              @if (routeText(l); as route) {
                <p class="text-secondary" data-testid="loan-route">{{ route.key | translate: route.params }}</p>
              }
              @if (l.status === 'RECHAZADO' || l.status === 'DESCARTADO') {
                @if (l.rejectionReason) {
                  <p data-testid="rejection-reason">
                    <strong>{{ 'association.requests.fields.rejectionReason' | translate }}:</strong> {{ l.rejectionReason }}
                  </p>
                }
              }
              <bba-stepper [label]="'association.requests.page.progress' | translate" [steps]="progress()" data-testid="progress" />
              <div class="actions">
                @if (has('EDIT')) {
                  <bba-button
                    variant="outlined"
                    icon="edit"
                    data-testid="edit-terms"
                    [label]="'association.requests.page.edit' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="editTerms()"
                  />
                }
                @if (has('RECEIVE')) {
                  <bba-button
                    variant="filled"
                    icon="fact_check"
                    data-testid="receive"
                    [label]="'association.requests.page.receive' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="receive()"
                  />
                }
                @if (has('APPROVE_CREDIT')) {
                  <bba-button
                    variant="filled"
                    icon="check"
                    data-testid="approve-credit"
                    [label]="'association.approvals.approve.open' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="approveCredit()"
                  />
                }
                @if (has('REJECT_CREDIT')) {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="reject-credit"
                    [label]="'association.approvals.reject' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="rejectCredit()"
                  />
                }
                @if (has('SIGN_RELEASE')) {
                  <bba-button
                    variant="filled"
                    icon="how_to_reg"
                    data-testid="sign-release"
                    [label]="'association.approvals.sign.open' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="signRelease()"
                  />
                }
                @if (has('REJECT_RELEASE')) {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="reject-release"
                    [label]="'association.approvals.reject' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="rejectRelease()"
                  />
                }
                @if (has('DISCARD')) {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="discard"
                    [label]="'association.requests.page.discard' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="discard()"
                  />
                }
                @if (has('ISSUE_PROMISSORY')) {
                  <bba-button
                    variant="filled"
                    icon="receipt_long"
                    data-testid="issue-promissory"
                    [label]="'association.requests.page.issue' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="issue()"
                  />
                }
                @if (has('FILE_SIGNED')) {
                  <bba-button
                    variant="filled"
                    icon="upload"
                    data-testid="file-signed"
                    [label]="'association.requests.page.fileSigned' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="fileSigned()"
                  />
                }
              </div>
            </bba-card>

            <bba-card id="sec-documents" [heading]="'association.requests.page.documents' | translate">
              <bba-key-value data-testid="numbers" [items]="numbers()" />
              <div class="actions">
                @if (has('PRINT_SOLICITUD')) {
                  <bba-button
                    variant="outlined"
                    icon="print"
                    data-testid="print-solicitud"
                    [label]="'association.requests.page.printRequest' | translate"
                    (clicked)="open('SOLICITUD')"
                  />
                }
                @if (has('PRINT_CONTRATO')) {
                  <bba-button
                    variant="outlined"
                    icon="print"
                    data-testid="print-contrato"
                    [label]="'association.requests.page.printContract' | translate"
                    (clicked)="open('CONTRATO')"
                  />
                }
                @if (has('PRINT_PAGARE')) {
                  <bba-button
                    variant="outlined"
                    icon="print"
                    data-testid="print-pagare"
                    [label]="'association.requests.page.printPromissory' | translate"
                    (clicked)="open('PAGARE')"
                  />
                }
              </div>
              @if (l.signedPromissory; as signed) {
                <div class="signed" data-testid="signed-promissory">
                  <bba-key-value [items]="signedItems(l)" />
                  @if (signed.url) {
                    <a class="link" data-testid="signed-link" [href]="signed.url" target="_blank" rel="noopener noreferrer">{{
                      'association.requests.page.signedLink' | translate
                    }}</a>
                  }
                </div>
              }
            </bba-card>

            <bba-card id="sec-terms" [heading]="'association.requests.page.terms' | translate">
              <bba-key-value data-testid="terms" [items]="terms()" />
            </bba-card>

            @if (l.round || l.analysisResult) {
              <bba-card id="sec-credit" [heading]="'association.requests.page.credit' | translate">
                <bba-key-value data-testid="credit" [items]="creditItems(l)" />
                @if (l.round; as round) {
                  <bba-stepper
                    data-testid="credit-round"
                    [label]="'association.requests.page.credit' | translate"
                    [steps]="roundSteps('credit', round.steps)"
                  />
                }
              </bba-card>
            }

            @if (l.releaseRound; as release) {
              <bba-card [heading]="'association.requests.page.release' | translate">
                <p class="text-secondary" data-testid="release-status">
                  {{ 'association.requests.round.' + release.status | translate }}
                </p>
                <bba-stepper
                  data-testid="signatures"
                  [label]="'association.requests.page.release' | translate"
                  [steps]="signatureSteps(l)"
                />
              </bba-card>
            }

            @if (l.disbursement) {
              <bba-card [heading]="'association.requests.page.disbursement' | translate">
                <bba-key-value data-testid="disbursement" [items]="disbursementItems(l)" />
              </bba-card>
            } @else if (l.status === 'AUTORIZADO') {
              <bba-card [heading]="'association.requests.page.disbursement' | translate">
                <p class="text-secondary" data-testid="disbursement-pending">
                  {{ 'association.requests.page.disbursementPending' | translate }}
                </p>
              </bba-card>
            }

            <bba-card id="sec-plan" class="wide" [heading]="'association.requests.page.plan' | translate">
              @if (l.plan; as plan) {
                <p class="text-secondary" data-testid="plan-source">{{ 'association.requests.plan.' + plan.source | translate }}</p>
                <bba-table data-testid="plan" [stickyFirstColumn]="true" [label]="'association.requests.page.plan' | translate">
                  <thead>
                    <tr>
                      <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                      <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                      <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.opening' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.interest' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.capital' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of plan.instalments; track row.number) {
                      <tr [attr.data-number]="row.number">
                        <th scope="row" class="num">{{ row.number }}</th>
                        <td class="cell-nowrap" data-testid="plan-due">{{ day(row.dueOn) }}</td>
                        <td class="num hide-sm" data-testid="plan-opening">{{ amount(row.opening) }}</td>
                        <td class="num" data-testid="plan-payment">{{ amount(row.payment) }}</td>
                        <td class="num" data-testid="plan-interest">{{ amount(row.interest) }}</td>
                        <td class="num" data-testid="plan-capital">{{ amount(row.capital) }}</td>
                        <td class="num" data-testid="plan-closing">{{ amount(row.closing) }}</td>
                      </tr>
                    }
                  </tbody>
                  <tfoot>
                    <tr data-testid="plan-totals">
                      <th scope="row" colspan="3">{{ 'association.simulator.plan.totals' | translate }}</th>
                      <td class="num" data-testid="total-payments">{{ amount(plan.totals.payments) }}</td>
                      <td class="num" data-testid="total-interest">{{ amount(plan.totals.interest) }}</td>
                      <td class="num" data-testid="total-capital">{{ amount(plan.totals.capital) }}</td>
                      <td></td>
                    </tr>
                  </tfoot>
                </bba-table>
              }
            </bba-card>

            <bba-loan-collections id="sec-collections" [loan]="l" [reloadLoan]="reloadLoan" />

            <bba-card id="sec-history" class="wide" [heading]="'association.requests.page.history' | translate">
              <bba-table data-testid="history" [label]="'association.requests.page.history' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.requests.history.at' | translate }}</th>
                    <th scope="col">{{ 'association.requests.history.event' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.requests.history.actor' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.requests.history.detail' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of l.history ?? []; track $index) {
                    <tr [attr.data-event]="row.action">
                      <td class="cell-nowrap">{{ instant(row.at) }}</td>
                      <td>
                        {{ eventLabel(row.action) }}
                        @if (row.flagged) {
                          <bba-status-tag tone="warning" [label]="'association.requests.history.flagged' | translate" />
                        }
                      </td>
                      <td class="hide-sm" data-testid="history-actor">{{ row.actor?.name ?? '—' }}</td>
                      <td class="hide-sm text-secondary">{{ detail(row.detail) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          </div>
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
    .sections {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--space-4);
      align-items: start;
      @include bp.up(md) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
    .wide {
      grid-column: 1 / -1;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin-top: var(--space-3);
    }
    .signed {
      margin-top: var(--space-3);
    }
    .link {
      display: inline-block;
      margin-top: var(--space-2);
    }
    .meta {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .meta .link {
      margin-top: 0;
    }
    bba-card {
      scroll-margin-top: var(--space-4);
    }
    p {
      margin: 0 0 var(--space-3);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class RequestPage {
  readonly id = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly decisions = inject(LoanDecisions);
  private readonly files = inject(FileDownload);
  private readonly translate = inject(TranslateService);
  private readonly events = inject(EventFormatter);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the request was opened from>" (Autorizaciones, Excepciones, a lot...), else the requests list (UX-2, UX-35). */
  protected readonly back = this.origin.back({
    url: '/asociacion/solicitudes',
    label: this.translate.instant('association.requests.list.title') as string
  });
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly conflict = signal(false);
  protected readonly exporting = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly loan = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.loan : null;
  });
  private readonly actions = computed(() => {
    const loan = this.loan();
    return loan ? loanActions(loan, (code) => this.session.can(code)) : new Set<LoanAction>();
  });
  protected readonly progress = computed<StepperStep[]>(() => {
    const loan = this.loan();
    if (!loan) return [];
    return progressOf(loan).map((item) => ({
      label: this.translate.instant(`association.requests.progress.${item.stage}`) as string,
      state: item.state
    }));
  });
  /** The in-page index: the sections this loan shows. */
  protected readonly index = computed<SectionIndexItem[]>(() => {
    const loan = this.loan();
    if (!loan) return [];
    const ids: [string, boolean][] = [
      ['next', true],
      ['documents', true],
      ['terms', true],
      ['credit', !!(loan.round || loan.analysisResult)],
      ['plan', !!loan.plan],
      ['collections', (loan.payments ?? []).length > 0 || ['VIGENTE', 'PAGADO'].includes(loan.status)],
      ['history', true]
    ];
    return ids.filter(([, shown]) => shown).map(([id]) => ({ id: `sec-${id}`, label: this.t(`page.sections.${id}`) }));
  });
  protected readonly numbers = computed<KeyValueItem[]>(() => {
    const loan = this.loan();
    if (!loan) return [];
    return [
      { label: this.t('numbers.folio'), value: loan.folio, mono: true },
      { label: this.t('numbers.request'), value: loan.requestReference ?? null, mono: true },
      { label: this.t('numbers.contract'), value: loan.contractNumber ?? null, mono: true },
      { label: this.t('numbers.promissory'), value: loan.promissory?.number ?? null, mono: true },
      { label: this.t('numbers.loan'), value: loan.loanNumber ?? null, mono: true },
      { label: this.t('numbers.order'), value: loan.orderNumber ?? null, mono: true }
    ];
  });
  protected readonly terms = computed<KeyValueItem[]>(() => {
    const loan = this.loan();
    if (!loan) return [];
    const items: KeyValueItem[] = [
      { label: this.t('fields.member'), value: `${loan.memberName} · ${loan.memberNumber}` },
      { label: this.t('fields.product'), value: this.translate.instant(`association.simulator.product.${loan.product}`) as string },
      { label: this.t('fields.amount'), value: this.amount(loan.amount) },
      { label: this.t('fields.rate'), value: `${bpsToPercent(loan.rateBps)} %` },
      { label: this.t('fields.band'), value: this.bandText(loan.band) },
      { label: this.t('fields.method'), value: this.translate.instant(`association.simulator.method.${loan.method}`) as string },
      { label: this.t('fields.policy'), value: this.translate.instant(`association.simulator.policy.${loan.policy}`) as string },
      { label: this.t('fields.disbursedOn'), value: formatDate(loan.disbursedOn) }
    ];
    if (loan.termMonths != null)
      items.push({
        label: this.t('fields.term'),
        value: this.translate.instant('association.simulator.result.termValue', { count: loan.termMonths }) as string
      });
    if (loan.maturityOn) items.push({ label: this.t('fields.maturity'), value: formatDate(loan.maturityOn) });
    if (loan.dayBase != null)
      items.push({
        label: this.t('fields.dayBase'),
        value: this.translate.instant(`association.simulator.dayBase.${loan.dayBase}`) as string
      });
    if (loan.fee != null) items.push({ label: this.t('fields.fee'), value: this.amount(loan.fee) });
    if (loan.vehicleNote) items.push({ label: this.t('fields.vehicleNote'), value: loan.vehicleNote });
    items.push({ label: this.t('fields.purpose'), value: loan.purpose });
    return items;
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected has(action: LoanAction): boolean {
    return this.actions().has(action);
  }

  protected tone(status: string) {
    return toneOfStatus(status);
  }

  protected amount(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** A history row's detail in words: each field's Spanish name and formatted value, never a key, an id or cents (UX-6). */
  protected detail(detail: unknown): string {
    const payload = detail && typeof detail === 'object' ? (detail as Record<string, unknown>) : null;
    return this.events
      .describe({ action: '', payload }, { context: 'loan' })
      .rows.map((row) => `${row.label}: ${row.value}`)
      .join(' · ');
  }

  /** The history's event as words (the event catalogue, the loan's wording); one it lacks shows its stored code. */
  protected eventLabel(action: string): string {
    return this.events.label(action, 'loan').text;
  }

  private t(key: string): string {
    return this.translate.instant(`association.requests.${key}`) as string;
  }

  private bandText(band: string): string {
    const key = `association.rates.band.${band}`;
    const text = this.translate.instant(key) as string;
    return text === key ? band : text;
  }

  /** Who decides the credit and by which route (BR-ASO-016, BR-ASO-017): read here, decided on the approvals page. */
  protected routeText(loan: AssociationLoanResponse): { key: string; params: Record<string, unknown> } | null {
    const route = routeOf(loan);
    if (!route) return null;
    return { key: `association.requests.route.${loan.status === 'EN_APROBACION' ? 'pending' : 'decided'}.${route}`, params: {} };
  }

  protected signedItems(loan: AssociationLoanResponse): KeyValueItem[] {
    const signed = loan.signedPromissory;
    if (!signed) return [];
    return [
      { label: this.t('signed.signedOn'), value: formatDate(signed.signedOn) },
      { label: this.t('signed.reference'), value: signed.contractSignedReference, mono: true },
      { label: this.t('signed.uploadedAt'), value: formatInstant(signed.uploadedAt) },
      { label: this.t('signed.sha256'), value: signed.sha256, mono: true }
    ];
  }

  protected creditItems(loan: AssociationLoanResponse): KeyValueItem[] {
    const items: KeyValueItem[] = [
      { label: this.t('fields.analysis'), value: loan.analysisResult ? this.t(`analysis.${loan.analysisResult}`) : null },
      { label: this.t('fields.analysisText'), value: loan.analysisText ?? null }
    ];
    if (loan.approvedAt) items.push({ label: this.t('fields.approvedAt'), value: formatInstant(loan.approvedAt) });
    return items;
  }

  protected roundSteps(
    kind: 'credit' | 'release',
    steps: readonly { kind: string; at: string; actor?: { name?: string | null } }[]
  ): StepperStep[] {
    return steps.map((step) => ({
      label: this.t(`${kind}.step.${step.kind}`),
      state: step.kind === 'REJECT' ? 'rejected' : 'done',
      detail: step.actor?.name ? `${step.actor.name} · ${formatInstant(step.at)}` : formatInstant(step.at)
    }));
  }

  /** The release's two signatures, in order: the seat and when; the second waits until it is made (BR-ASO-020). */
  protected signatureSteps(loan: AssociationLoanResponse): StepperStep[] {
    const signed = loan.signatures ?? [];
    const steps: StepperStep[] = signed.map((signature) => ({
      label: this.t(`seat.${signature.seat}`),
      state: 'done',
      detail: formatInstant(signature.signedAt)
    }));
    const rejected = loan.status === 'RECHAZADO' && loan.releaseRound?.status === 'REJECTED';
    for (let index = steps.length; index < 2; index++)
      steps.push({
        label: this.t(index === 0 ? 'release.first' : 'release.second'),
        state: rejected ? 'rejected' : index === signed.length ? 'current' : 'pending'
      });
    return steps;
  }

  protected disbursementItems(loan: AssociationLoanResponse): KeyValueItem[] {
    const disbursement = loan.disbursement;
    if (!disbursement) return [];
    const items: KeyValueItem[] = [
      { label: this.t('disbursement.number'), value: disbursement.number, mono: true },
      { label: this.t('disbursement.method'), value: this.t(`disbursement.methods.${disbursement.method}`) },
      { label: this.t('disbursement.reference'), value: disbursement.reference, mono: true },
      { label: this.t('disbursement.date'), value: formatDate(disbursement.disbursedOn) },
      { label: this.t('disbursement.amount'), value: this.amount(disbursement.amount) }
    ];
    if (disbursement.balance != null) {
      items.push({ label: this.t('disbursement.balance'), value: this.amount(disbursement.balance) });
      items.push({ label: this.t('disbursement.interestDue'), value: this.amount(disbursement.interestDue ?? 0) });
      items.push({ label: this.t('disbursement.arrears'), value: this.amount(disbursement.arrears ?? 0) });
      items.push({ label: this.t('disbursement.payments'), value: String(disbursement.paymentsApplied) });
    }
    return items;
  }

  protected open(kind: DocumentKind): void {
    void this.origin.open(`/asociacion/solicitudes/${this.id()}/documento/${documentSlug(kind)}`);
  }

  /** The read a confirmation waits for, and the collections section runs after its own writes. */
  protected readonly reloadLoan = (): Promise<void> => this.reload();

  protected async reload(): Promise<void> {
    const keep = this.load().state === 'ready';
    if (!keep) this.load.set({ state: 'loading' });
    try {
      const loan = await firstValueFrom(this.api.getAssociationLoan({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', loan });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A write's dialog answered: a loan (saved), `conflict` (a `412`: reload and review) or nothing (cancelled). */
  private async done(result: AssociationLoanResponse | 'conflict' | undefined, toastKey: string): Promise<void> {
    if (!result) return;
    this.failure.set(null);
    this.conflict.set(result === 'conflict');
    if (result !== 'conflict') this.toast.success(toastKey);
    await this.reload();
  }

  protected async editTerms(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const result = await firstValueFrom(
        this.dialog
          .open<TermsDialog, TermsDialogData, AssociationLoanResponse | 'conflict'>(TermsDialog, {
            ...dialogSize('md'),
            data: { loan },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      await this.done(result, 'association.requests.terms.saved');
    });
  }

  protected async receive(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const result = await firstValueFrom(
        this.dialog
          .open<ReceiveDialog, ReceiveDialogData, AssociationLoanResponse | 'conflict'>(ReceiveDialog, {
            ...dialogSize('md'),
            data: { loan },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      await this.done(result, 'association.requests.receive.saved');
    });
  }

  protected async issue(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const result = await firstValueFrom(
        this.dialog
          .open<PromissoryDialog, PromissoryDialogData, AssociationLoanResponse | 'conflict'>(PromissoryDialog, {
            ...dialogSize('sm'),
            data: { loan },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      await this.done(result, 'association.requests.issue.saved');
    });
  }

  protected async fileSigned(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const result = await firstValueFrom(
        this.dialog
          .open<SignedPromissoryDialog, SignedPromissoryDialogData, AssociationLoanResponse | 'conflict'>(SignedPromissoryDialog, {
            ...dialogSize('md'),
            data: { loan },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      await this.done(result, 'association.requests.signed.saved');
    });
  }

  /** UC-ASO-045: the credit's approval, with the confirmation of the planned date (BR-ASO-017). */
  protected async approveCredit(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const result = await this.decisions.approve({
        loanId: loan.id,
        version: loan.version,
        folio: loan.folio,
        memberName: loan.memberName,
        amount: loan.amount
      });
      await this.done(result, 'association.approvals.approve.done');
    });
  }

  /** UC-ASO-046: the credit's rejection with its reason. */
  protected async rejectCredit(): Promise<void> {
    const loan = this.loan();
    if (!loan) return;
    const done = await this.decisions.rejectCredit({ id: loan.id, version: loan.version, folio: loan.folio }, this.reloadLoan);
    if (done) this.toast.success('association.approvals.rejectCredit.done');
    else await this.reload();
  }

  /** UC-ASO-050: a signature for one of the seats the person holds that have not signed (the second authorises the loan). */
  protected async signRelease(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      if (!loan) return;
      const seats = freeSeats(loan.signatures, (code) => this.session.can(code));
      const result = await this.decisions.sign({ loanId: loan.id, version: loan.version, folio: loan.folio, seats });
      await this.done(
        result,
        result && result !== 'conflict' && result.status === 'AUTORIZADO'
          ? 'association.approvals.sign.authorised'
          : 'association.approvals.sign.done'
      );
    });
  }

  /** UC-ASO-051: the release's rejection with its reason; it ends the loan. */
  protected async rejectRelease(): Promise<void> {
    const loan = this.loan();
    if (!loan) return;
    const done = await this.decisions.rejectRelease({ id: loan.id, version: loan.version, folio: loan.folio }, this.reloadLoan);
    if (done) this.toast.success('association.approvals.rejectRelease.done');
    else await this.reload();
  }

  /** UC-ASO-058: a quote leaves the work queue and keeps its folio as history. */
  protected async discard(): Promise<void> {
    const loan = this.loan();
    if (!loan) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.requests.discard.title',
        message: 'association.requests.discard.message',
        params: { folio: loan.folio },
        tone: 'warn',
        confirmLabel: 'association.requests.discard.confirm',
        icon: 'block',
        refresh: this.reloadLoan,
        action: () =>
          firstValueFrom(this.api.discardAssociationLoanQuote({ path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } }))
      })
    );
    if (!done) return;
    this.toast.success('association.requests.discard.done');
  }

  protected async download(): Promise<void> {
    const loan = this.loan();
    if (!loan || this.exporting()) return;
    this.exporting.set(true);
    this.failure.set(null);
    try {
      await this.files.get(`/api/v1/association/loans/${loan.id}/plan`, { format: 'xlsx' }, XLSX, `plan-${loan.folio}.xlsx`);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.exporting.set(false);
    }
  }
}
