import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { AssociationLoanResponse, DisbursementDocumentResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PrintHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { bpsToPercent } from '../members/member-rules';
import { documentMatchesLoan } from '../loans/request-rules';
import { PAYEE_TONE, VOID_REASON_MAX, mayVoid, payeeState } from './disbursement-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'mismatch' }
  | { state: 'ready'; document: DisbursementDocumentResponse; loan: AssociationLoanResponse | null };

/**
 * The print view of a loan's disbursement order (UC-ASO-056; ADR-0024: the browser prints, the server makes no PDF). It renders only
 * the data of `GET /disbursement-orders/{loanId}/document`; when the reader may open the loan, it first compares the order's
 * `termsHash` with the hash of the loan's own terms (BR-ASO-018) and refuses to show an order that differs. The wording is the
 * web's, marked "Modelo de prueba · pendiente de revisión legal". For a disbursed loan the page also offers the void of its
 * disbursement (UC-ASO-054, another person than the recorder, while no payment is applied), whose reason is asked on the way.
 */
@Component({
  selector: 'bba-order-page',
  imports: [
    BannerComponent,
    ButtonComponent,
    ErrorStateComponent,
    KeyValueComponent,
    PrintHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="'association.order.title' | translate"
      [subtitle]="'association.order.subtitle' | translate"
      [label]="'association.order.print' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
    >
      <div actions class="header-actions">
        <bba-button
          variant="text"
          icon="arrow_back"
          data-testid="page-back"
          [label]="'association.order.back' | translate: { label: parent().label }"
          (clicked)="back()"
        />
        @if (canVoid()) {
          <bba-button
            variant="outlined"
            tone="warn"
            icon="block"
            data-testid="void-disbursement"
            [label]="'association.order.void.open' | translate"
            (clicked)="voidDisbursement()"
          />
        }
      </div>
    </bba-print-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner class="no-print" [label]="'association.order.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state class="no-print" [error]="$any(load()).error" (retry)="reload()" />
      }
      @case ('mismatch') {
        <bba-banner class="no-print" tone="danger" data-testid="order-mismatch">{{ 'association.order.mismatch' | translate }}</bba-banner>
      }
      @default {
        @if (document(); as d) {
          @if (blockedByPayments()) {
            <bba-banner class="no-print" tone="info" data-testid="void-blocked">{{
              'association.order.void.blocked' | translate
            }}</bba-banner>
          }
          <article class="paper" data-testid="order">
            <bba-banner tone="warning" data-testid="order-notice">{{ 'association.order.notice.' + d.notice | translate }}</bba-banner>
            <h2 class="doc-title">{{ 'association.order.title' | translate }} {{ d.orderNumber }}</h2>
            <bba-key-value data-testid="order-numbers" [items]="numbers()" />
            <bba-key-value data-testid="order-terms" [items]="terms()" />

            <section>
              <h3 class="part">{{ 'association.order.payee.title' | translate }}</h3>
              @if (d.payee; as payee) {
                <bba-key-value data-testid="order-payee" [items]="payeeItems()" />
                <p class="methods" data-testid="order-methods">
                  {{ 'association.order.methods' | translate }}: {{ methodsText() }}
                  <bba-status-tag [tone]="payeeTone()" [label]="'association.disbursements.payee.' + payeeKey() | translate" />
                </p>
              } @else {
                <p data-testid="order-no-payee">{{ 'association.order.payee.none' | translate }}</p>
              }
            </section>

            <section>
              <h3 class="part">{{ 'association.order.signatures' | translate }}</h3>
              <bba-key-value data-testid="order-signatures" [items]="signatures()" />
            </section>

            @if (d.disbursement; as paid) {
              <section>
                <h3 class="part">{{ 'association.order.disbursement.title' | translate }}</h3>
                <bba-key-value data-testid="order-disbursement" [items]="disbursementItems(paid)" />
              </section>
            }

            <div class="lines">
              <div class="line">
                <span>{{ 'association.order.line.treasurer' | translate }}</span>
                <span class="text-secondary">{{ 'association.order.line.date' | translate }}</span>
              </div>
            </div>

            <footer class="foot">
              <p>{{ 'association.order.footer' | translate }}</p>
              <p class="mono" data-testid="order-hash">{{ 'association.documents.hash' | translate }}: {{ d.termsHash }}</p>
            </footer>
          </article>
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
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .paper {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      padding: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
    }
    .paper p {
      margin: 0;
    }
    .doc-title {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .part {
      margin: 0 0 var(--space-2);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .methods {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin-top: var(--space-2);
    }
    .lines {
      margin-top: var(--space-6);
    }
    .line {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      gap: var(--space-3);
      padding-top: var(--space-2);
      border-top: 1px solid var(--text-primary);
    }
    .foot {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      overflow-wrap: anywhere;
    }
    @media print {
      .paper {
        border: none;
        padding: 0;
      }
    }
  `
})
export class OrderPage {
  readonly loanId = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);
  private readonly origin = inject(OriginNav);
  /** "Volver a <the page the order was opened from>", else Tesorería (its disbursed view once the order is paid). */
  private readonly opener = this.origin.back({
    url: '/asociacion/desembolsos',
    label: this.translate.instant('association.disbursements.title') as string
  });
  protected readonly parent = computed(() =>
    this.opener.fromOrigin || !this.recorded() ? this.opener : { ...this.opener, url: '/asociacion/desembolsos?vista=desembolsados' }
  );

  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;
  protected readonly document = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.document : null;
  });
  private readonly loan = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.loan : null;
  });
  protected readonly cut = computed(() => {
    const d = this.document();
    return d ? `${d.orderNumber} · ${d.member.name}` : '';
  });
  /** The live disbursement as the loan's page reads it (it holds the id the void needs), when the reader may open the loan. */
  private readonly recorded = computed(() => this.loan()?.disbursement ?? null);
  protected readonly canVoid = computed(() => {
    const paid = this.recorded();
    return !!paid && this.session.can('association_disbursement.void') && mayVoid(paid);
  });
  protected readonly blockedByPayments = computed(() => {
    const paid = this.recorded();
    return !!paid && paid.status === 'REGISTRADO' && paid.paymentsApplied > 0 && this.session.can('association_disbursement.void');
  });
  protected readonly payeeKey = computed(() => payeeState(this.document()?.payee));
  protected readonly payeeTone = computed(() => PAYEE_TONE[payeeState(this.document()?.payee)]);
  protected readonly methodsText = computed(() =>
    (this.document()?.methods ?? [])
      .map((method) => this.translate.instant(`association.requests.disbursement.methods.${method}`) as string)
      .join(', ')
  );

  protected readonly numbers = computed<KeyValueItem[]>(() => {
    const d = this.document();
    if (!d) return [];
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    return [
      { label: t('order'), value: d.orderNumber, mono: true },
      { label: t('loan'), value: d.loanNumber, mono: true },
      { label: this.translate.instant('association.requests.numbers.folio') as string, value: d.folio, mono: true },
      { label: this.translate.instant('association.requests.numbers.contract') as string, value: d.contractNumber ?? null, mono: true },
      { label: t('association'), value: d.association },
      { label: t('releasedAt'), value: formatInstant(d.releasedAt) }
    ];
  });
  protected readonly terms = computed<KeyValueItem[]>(() => {
    const d = this.document();
    if (!d) return [];
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    const items: KeyValueItem[] = [
      { label: t('member'), value: `${d.member.name} · ${d.member.number}` },
      {
        label: this.translate.instant('association.requests.fields.product') as string,
        value: this.translate.instant(`association.simulator.product.${d.product}`) as string
      },
      { label: t('amount'), value: `Q ${formatMoney(d.amount)}` },
      { label: this.translate.instant('association.requests.fields.rate') as string, value: `${bpsToPercent(d.rateBps)} %` },
      { label: t('disbursedOn'), value: formatDate(d.disbursedOn) }
    ];
    if (d.termMonths != null)
      items.push({
        label: this.translate.instant('association.requests.fields.term') as string,
        value: this.translate.instant('association.simulator.result.termValue', { count: d.termMonths }) as string
      });
    items.push({ label: this.translate.instant('association.requests.fields.purpose') as string, value: d.purpose });
    return items;
  });
  protected readonly payeeItems = computed<KeyValueItem[]>(() => {
    const payee = this.document()?.payee;
    if (!payee) return [];
    const t = (key: string) => this.translate.instant(`association.order.payee.${key}`) as string;
    return [
      { label: t('bank'), value: payee.bankName },
      { label: t('type'), value: this.translate.instant(`association.members.bank.type.${payee.accountType}`) as string },
      // The number as the server gives it to this reader: masked unless they hold `association_member.bank_read` (UC-ASO-056).
      { label: t('number'), value: payee.accountNumber, mono: true }
    ];
  });
  protected readonly signatures = computed<KeyValueItem[]>(() =>
    (this.document()?.signatures ?? []).map((signature) => ({
      label: this.translate.instant(`association.requests.seat.${signature.seat}`) as string,
      value: formatInstant(signature.signedAt)
    }))
  );

  constructor() {
    effect(() => {
      this.loanId();
      untracked(() => void this.reload());
    });
  }

  protected disbursementItems(paid: NonNullable<DisbursementDocumentResponse['disbursement']>): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    return [
      { label: t('number'), value: paid.number, mono: true },
      { label: t('method'), value: this.translate.instant(`association.requests.disbursement.methods.${paid.method}`) as string },
      { label: t('disbursedOn'), value: formatDate(paid.disbursedOn) }
    ];
  }

  protected back(): void {
    void this.router.navigateByUrl(this.parent().url);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const document = await firstValueFrom(this.api.getAssociationDisbursementOrderDocument({ path: { loanId: this.loanId() } }));
      // The loan also holds the disbursement's id for the void; a reader without the loans' book prints the order all the same.
      const loan = await firstValueFrom(this.api.getAssociationLoan({ path: { id: this.loanId() } })).catch(() => null);
      if (generation !== this.generation) return;
      // BR-ASO-018: the order is shown only when it is the approved terms the loan holds.
      const same = loan ? await documentMatchesLoan(document, loan) : true;
      this.load.set(same ? { state: 'ready', document, loan } : { state: 'mismatch' });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-054: reverses the entry and puts the order back in Treasury's list; the reason is one line. */
  protected voidDisbursement(): void {
    const paid = this.recorded();
    if (!paid) return;
    this.confirm
      .confirm({
        title: 'association.order.void.title',
        message: 'association.order.void.message',
        warning: 'association.order.void.warning',
        params: { number: paid.number },
        tone: 'warn',
        confirmLabel: 'association.order.void.confirm',
        icon: 'block',
        reason: { label: 'association.order.void.reason', maxLength: VOID_REASON_MAX, singleLine: true },
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        // The list comes next: the confirmation waits for it to show.
        refresh: () => this.router.navigate(['/asociacion/desembolsos']),
        action: (reason) =>
          firstValueFrom(
            this.api.voidAssociationDisbursement(
              // The version the loan's answer carries for its disbursement (UC-ASO-043, TC-ASO-054-17).
              { path: { id: paid.id }, header: { 'If-Match': `"${paid.version}"` } },
              { reason }
            )
          )
      })
      .subscribe((done) => {
        if (done) this.toast.success('association.order.void.done', { number: paid.number });
        else void this.reload();
      });
  }
}
